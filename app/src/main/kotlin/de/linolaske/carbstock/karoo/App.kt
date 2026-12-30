package de.linolaske.carbstock.karoo

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import carbstock.core.Held
import carbstock.core.PauseCheck
import carbstock.core.PlanItemKind
import carbstock.core.checkPause
import carbstock.core.heldBack
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.HideSymbols
import io.hammerhead.karooext.models.InRideAlert
import io.hammerhead.karooext.models.Lap
import io.hammerhead.karooext.models.MapEffect
import io.hammerhead.karooext.models.OnLocationChanged
import io.hammerhead.karooext.models.OnNavigationState
import io.hammerhead.karooext.models.OnStreamState
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.ShowSymbols
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.Symbol
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos

const val POI_ACTION = "de.linolaske.carbstock.karoo.POI"
private const val LOG_LINES = 200
private const val OPEN_WITHIN_MS = 3_000L
/** The ride time is read this long after a pause began, when the last tick has surely arrived. */
private const val PAUSE_SETTLED_MS = 3_000L
/** Points that are to be removed stay this long on a map that was just opened, so that one sees them go. */
private const val SEEN_FOR_MS = 10_000L

/** What the probes read from the Karoo, by the name the rider knows it under. */
private val STREAMS = linkedMapOf(
    DataType.Type.SPEED to "Tempo",
    DataType.Type.POWER to "Leistung",
    DataType.Type.CALORIES to "Kalorien",
    DataType.Type.DISTANCE_TO_NEXT_TURN to "Abbiegen",
    DataType.Type.DISTANCE_TO_DESTINATION to "Route",
    DataType.Type.ELAPSED_TIME to "Fahrzeit",
    DataType.Type.ELEVATION_GRADE to "Steigung",
)

enum class RideStatus(val label: String) {
    IDLE("beendet"), RECORDING("läuft"), PAUSED("pausiert"), PAUSED_AUTO("pausiert (Auto-Pause)")
}

/** What the probes on the device have to show; [onDevice] = already seen on a Karoo on 28.12.2026. */
enum class Probe(val label: String, val onDevice: Boolean = false) {
    ASKS_BY_ITSELF("Frage geht in der Fahrt von selbst auf", true),
    FIELD_TAP("Antippen eines Feldes", true),
    NO_PAUSE_OR_LAP("Antwort ohne Pause und Runde", true),
    HINT("Hinweis nach 20 Sekunden", true),
    TEXT("Text liegt nach der Fahrt bereit", true),
    FIELD_REMOVED("Felder melden sich in der Fahrt ab und an", true),
    KEY_ANSWER("Antwort per Taste in der Fahrt"),
    DARK_HINT("Hinweis nach 2 Minuten bei dunklem Bildschirm"),
    RIDE_TIME_STANDS("Fahrzeit steht in der Pause still"),
    POINTS_REMOVED("Kartenpunkte verschwinden wieder"),
    ROUTE_VALUES("Kalorien, Leistung und Route"),
    HOTSPOT("Verbindung über den Hotspot des iPhones"),
    UPDATE("Update kommt an"),
}

/** Where a question came from. */
enum class Source { BUTTON, DELAYED, AUTOMATIC, FIELD }

class Prefs(context: Context, private val counters: Counters) {
    private val p = context.getSharedPreferences("carbstock", Context.MODE_PRIVATE)

    /** The only way to the settings file, so that no write goes uncounted. */
    private fun store(change: SharedPreferences.Editor.() -> Unit) {
        counters.writes++
        p.edit().apply(change).apply()
    }
    /** The question opens by itself when something is due, if Android allows it (setup step). */
    var askByItself: Boolean
        get() = p.getBoolean("ask", true)
        set(v) { store { putBoolean("ask", v) } }
    var holdBack: Boolean
        get() = p.getBoolean("holdBack", true)
        set(v) { store { putBoolean("holdBack", v) } }
    var searchUpdates: Boolean
        get() = p.getBoolean("updates", true)
        set(v) { store { putBoolean("updates", v) } }
    var manifest: String?
        get() = p.getString("manifestText", null)
        set(v) { store { putString("manifestText", v) } }
    var manifestAt: Long
        get() = p.getLong("manifestAt", 0)
        set(v) { store { putLong("manifestAt", v) } }
    var cleared: String
        get() = p.getString("cleared", "")!!
        set(v) { store { putString("cleared", v) } }
    var rideOpen: Boolean
        get() = p.getBoolean("rideOpen", false)
        set(v) { store { putBoolean("rideOpen", v) } }
    var rideMinute: Int
        get() = p.getInt("rideMinute", 0)
        set(v) { store { putInt("rideMinute", v) } }
    /** The text for the description of the last ride. */
    var rideText: String
        get() = p.getString("rideText", "")!!
        set(v) { store { putString("rideText", v) } }
    var proven: Set<String>
        get() = p.getStringSet("proven", emptySet())!!
        set(v) { store { putStringSet("proven", v) } }
    var installedVersion: Int
        get() = p.getInt("installedVersion", 0)
        set(v) { store { putInt("installedVersion", v) } }
    /** What the probes found out, newest first, one line each. */
    var log: String
        get() = p.getString("log", "")!!
        set(v) { store { putString("log", v) } }
}

/** Holds the connection to the Karoo and writes down what each probe shows. Nothing here ever leaves the device. */
class App : Application() {
    lateinit var prefs: Prefs
        private set
    lateinit var karoo: KarooSystemService
        private set
    lateinit var updates: Updates
        private set
    val handler = Handler(Looper.getMainLooper())
    var onChange: (() -> Unit)? = null

    /** How often the app woke for the plan, drew a picture and wrote to storage. */
    val counters = Counters()
    lateinit var fuel: Fuel
        private set
    var ride = RideStatus.IDLE
        private set
    var speedMps: Double? = null
    var turnM: Double? = null
    var calories: Double? = null
        private set
    var power: Double? = null
        private set
    var onRoute: Double? = null
        private set
    /** Ride time without pauses and current grade, as the Karoo sends them; the unit of the time is part of the probe. */
    var rideTime: Double? = null
        private set
    var grade: Double? = null
        private set
    var route = "keine"
        private set
    var location: Pair<Double, Double>? = null
    /** Counts pauses and laps, so that a question can tell whether its keys caused one. */
    var disturbances = 0
        private set

    /** The map page of the Karoo, while it is open. */
    var map: Emitter<MapEffect>? = null
        set(v) {
            field = v
            handler.removeCallbacks(removeSeenPoints)
            if (v == null) return
            if (points.isNotEmpty()) v.onNext(ShowSymbols(points))
            if (toRemove.isNotEmpty()) handler.postDelayed(removeSeenPoints, SEEN_FOR_MS)
        }
    private var points = emptyList<Symbol.POI>()

    /** Set by the question page when it really is on the screen. */
    var questionShownAt = 0L
    var questionOpen = false
    private var askedAt = 0L

    /** Subscriptions that only exist while they are needed, by what they are for. */
    private val consumers = linkedMapOf<String, String>()
    val subscriptions: Set<String> get() = consumers.keys.toSet()
    val listening get() = consumers.size
    var pageOpen = false
        set(v) { field = v; listen() }

    private var rideStartedAt = 0L
    private val received = HashMap<String, Int>()
    private val seenWithoutRoute = HashSet<String>()
    private var pausedAt = 0L
    private var timeInPause: Double? = null
    private val readInPause = Runnable { timeInPause = rideTime }

    private var toRemove = emptyList<String>()
    private val removeSeenPoints = Runnable { map?.let { remove(it) } }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this, counters)
        updates = Updates(this)
        fuel = Fuel(this)
        fuel.restore()
        val version = BuildConfig.VERSION_CODE
        if (prefs.installedVersion in 1 until version) prove(Probe.UPDATE)
        prefs.installedVersion = version
        karoo = KarooSystemService(this)
        karoo.connect { connected -> log("Karoo verbunden: ${if (connected) "ja" else "nein"}") }
        karoo.addConsumer { state: RideState ->
            rideState(when (state) {
                is RideState.Idle -> RideStatus.IDLE
                is RideState.Recording -> RideStatus.RECORDING
                is RideState.Paused -> if (state.auto) RideStatus.PAUSED_AUTO else RideStatus.PAUSED
            })
        }
    }

    /**
     * Data streams cost power (konzept-karoo.md 7.1): during a ride only what the plan needs, the probe values only
     * while the page is open, nothing otherwise.
     */
    fun listen() {
        val wanted = linkedSetOf<String>()
        if (pageOpen) wanted += listOf("lap", "location", "navigation") + STREAMS.keys
        val plan = fuel.plan
        if (ride != RideStatus.IDLE && plan != null) {
            wanted += listOf("lap", DataType.Type.ELAPSED_TIME)
            // without the permission the question never opens by itself, so nothing has to be held back
            if (prefs.askByItself && prefs.holdBack && Settings.canDrawOverlays(this)) wanted += listOf(DataType.Type.SPEED, DataType.Type.DISTANCE_TO_NEXT_TURN)
            if (plan.builtWithRoute) wanted += listOf("navigation", DataType.Type.DISTANCE_TO_DESTINATION)
        }
        (consumers.keys - wanted).toList().forEach { karoo.removeConsumer(consumers.remove(it)!!) }
        for (name in wanted - consumers.keys) consumers[name] = subscribe(name)
    }

    private fun subscribe(name: String): String = when (name) {
        "lap" -> karoo.addConsumer { lap: Lap -> lap(lap.number, lap.trigger) }
        "location" -> karoo.addConsumer { at: OnLocationChanged -> location = at.lat to at.lng; changed() }
        "navigation" -> karoo.addConsumer { nav: OnNavigationState ->
            when (val s = nav.state) {
                is OnNavigationState.NavigationState.NavigatingRoute -> navigation(s.routeDistance, s.reversed)
                is OnNavigationState.NavigationState.NavigatingToDestination -> navigation(null, false, "Ziel")
                else -> navigation(null, false)
            }
        }
        else -> karoo.addConsumer(OnStreamState.StartStreaming(name)) { e: OnStreamState ->
            onStream(name, (e.state as? StreamState.Streaming)?.dataPoint?.values ?: emptyMap())
        }
    }

    fun navigation(routeMeters: Double?, reversed: Boolean, otherwise: String = "keine") {
        fuel.navigation(routeMeters, reversed)
        val now = routeMeters?.let { "Route, ${(it / 100).toInt() / 10.0} km" } ?: otherwise
        if (now != route) {
            route = now
            log("Navigation: $now")
        }
    }

    /** One update of a data stream; an empty map means the Karoo has no value. */
    fun onStream(type: String, values: Map<String, Double>) {
        if (ride != RideStatus.IDLE && values.isNotEmpty()) received.merge(type, 1, Int::plus)
        when (type) {
            DataType.Type.SPEED -> speedMps = values[DataType.Field.SPEED]
            DataType.Type.POWER -> power = values[DataType.Field.POWER]
            DataType.Type.CALORIES -> {
                val v = values[DataType.Field.CALORIES]
                if (calories == null && v != null) log("Kalorien vom Karoo: ja, Leistung ${if (power == null) "ohne" else "mit"} Messer")
                calories = v
                if (v != null) prove(Probe.ROUTE_VALUES)
            }
            DataType.Type.DISTANCE_TO_NEXT_TURN -> turnM = values[DataType.Field.DISTANCE_TO_NEXT_TURN]
            DataType.Type.DISTANCE_TO_DESTINATION -> {
                val v = values[DataType.Field.ON_ROUTE]
                if (v != onRoute) log("Auf der Route: " + when (v) { null -> "kein Wert"; 0.0 -> "nein"; else -> "ja" })
                onRoute = v
                fuel.position(values[DataType.Field.DISTANCE_TO_DESTINATION], v)
            }
            DataType.Type.ELAPSED_TIME -> {
                rideTime = values[DataType.Field.ELAPSED_TIME]
                rideTime?.let {
                    withoutRoute("Fahrzeit", "Rohwert ${number(it)}")
                    // milliseconds of riding time without pauses
                    fuel.minute((it / 60_000).toInt())
                }
            }
            DataType.Type.ELEVATION_GRADE -> {
                grade = values[DataType.Field.ELEVATION_GRADE]
                grade?.let { withoutRoute("Steigung", "${number(it)} %") }
            }
        }
        if (pageOpen) changed()
    }

    private fun withoutRoute(what: String, value: String) {
        if (ride != RideStatus.IDLE && route == "keine" && seenWithoutRoute.add(what))
            log("Ohne geladene Route: $what kommt an ($value)")
    }

    fun rideState(now: RideStatus) {
        // the ride ended while the app was not running
        if (now == RideStatus.IDLE && ride == RideStatus.IDLE && prefs.rideOpen) fuel.rideEnded()
        if (now == ride) return
        if (ride != RideStatus.IDLE) fuel.saveMinute()
        val before = ride
        ride = now
        if (before == RideStatus.IDLE) {
            rideStartedAt = SystemClock.elapsedRealtime()
            received.clear()
            seenWithoutRoute.clear()
            fuel.rideStarted()
        }
        listen()
        pauseProbe(before, now)
        if (now == RideStatus.IDLE) {
            summarize()
            fuel.rideEnded()
        } else fuel.calculate()
        // the auto pause of a standing bike is not caused by a key
        if (now == RideStatus.PAUSED) disturbances++
        log("Fahrt: ${now.label}")
        // the text has to be there before the page after the end of the ride comes up, so it is renewed at every pause
        if (now != RideStatus.RECORDING && before != RideStatus.IDLE) copyText()
        changed()
    }

    fun askByItself(on: Boolean) {
        prefs.askByItself = on
        listen()
    }

    private fun pauseProbe(before: RideStatus, now: RideStatus) {
        val paused = now == RideStatus.PAUSED || now == RideStatus.PAUSED_AUTO
        if (paused && before == RideStatus.RECORDING) {
            pausedAt = SystemClock.elapsedRealtime()
            timeInPause = null
            handler.postDelayed(readInPause, PAUSE_SETTLED_MS)
        }
        if (paused) return
        handler.removeCallbacks(readInPause)
        if (now != RideStatus.RECORDING || before == RideStatus.IDLE) return
        val auto = if (before == RideStatus.PAUSED_AUTO) "Auto-Pause" else "Pause"
        val check = checkPause(timeInPause, rideTime, SystemClock.elapsedRealtime() - pausedAt)
        if (check == PauseCheck.STOOD_STILL) prove(Probe.RIDE_TIME_STANDS)
        log(when (check) {
            PauseCheck.STOOD_STILL -> "Fahrzeit stand in der Pause still ($auto)"
            PauseCheck.RAN_ON -> "Fahrzeit lief in der Pause weiter ($auto): ${number(timeInPause!!)} → ${number(rideTime!!)}"
            PauseCheck.TOO_SHORT -> "Fahrzeit nicht geprüft: Pause mindestens 10 Sekunden lang"
            PauseCheck.NO_VALUE -> "Fahrzeit nicht geprüft: kein Wert vom Karoo"
        })
    }

    /** How often the Karoo delivered during the ride: one of the things the app has to know to save power. */
    private fun summarize() {
        val seconds = (SystemClock.elapsedRealtime() - rideStartedAt) / 1000
        log("Datenströme in $seconds s: " + STREAMS.entries.joinToString(", ") { "${it.value} ${received[it.key] ?: 0}" })
    }

    private fun number(v: Double) = if (v == Math.rint(v)) v.toLong().toString() else String.format(Locale.GERMANY, "%.1f", v)

    /** The Karoo shows a field only on visible pages, or keeps it registered: the log tells which. */
    fun fieldRemoved() {
        log("Feld abgemeldet")
    }

    /** Does a hint arrive on time with a dark screen? Nothing keeps the Karoo awake for it. */
    fun alertLater(ms: Long) {
        val from = SystemClock.elapsedRealtime()
        handler.postDelayed({
            val after = Math.round((SystemClock.elapsedRealtime() - from) / 1000.0)
            val sent = alert("CarbStock Test", "Siehst du diesen Hinweis?")
            log((if (sent) "Hinweis gesendet" else "Hinweis: keine Verbindung zum Karoo") + " (nach $after s statt ${ms / 1000} s)")
            if (sent && ms >= 60_000 && !getSystemService(PowerManager::class.java).isInteractive) prove(Probe.DARK_HINT)
        }, ms)
    }

    fun lap(number: Int, trigger: String) {
        disturbances++
        log("Runde $number ($trigger)")
    }

    /** Opens the question from wherever we are and writes down when Android or the Karoo did not let it. */
    fun ask(source: Source, item: String? = null) {
        askedAt = SystemClock.elapsedRealtime()
        val asked = askedAt
        startActivity(Intent(this, QuestionActivity::class.java)
            .putExtra("source", source.name)
            .putExtra("item", item)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        handler.postDelayed({
            if (questionShownAt >= asked) return@postDelayed
            val allowed = if (Settings.canDrawOverlays(this)) "mit" else "ohne"
            log("Frage ging NICHT von selbst auf ($allowed Erlaubnis „Über anderen Apps“)")
            val food = fuel.ride?.open()?.any { it.item.id == item && it.item.kind == PlanItemKind.EAT } == true
            alert(if (food) "Essen?" else "Trinken?", "Die Frage durfte nicht aufgehen. Tippe auf ein CarbStock-Feld.")
        }, OPEN_WITHIN_MS)
    }

    fun alert(title: String, detail: String): Boolean = karoo.dispatch(InRideAlert(
        id = "carbstock", icon = R.drawable.ic_carbstock, title = title, detail = detail, autoDismissMs = 8_000,
        backgroundColor = R.color.card, textColor = R.color.ink,
    ))

    fun copyText() {
        val text = fuel.pasteText() ?: return
        runCatching {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("CarbStock", text))
        }.onSuccess { log("Text in der Zwischenablage (Fahrt: ${ride.label})") }
            .onFailure { log("Zwischenablage ging nicht: ${it.javaClass.simpleName}") }
    }

    /** Three points around the rider, about 150 m away, one with a button in its window. */
    fun showPoints(): String {
        val (lat, lng) = location ?: return "Noch kein Standort vom Karoo. Warte kurz auf GPS."
        val step = 150.0 / 111_000
        val east = step / cos(Math.toRadians(lat))
        points = listOf(
            Symbol.POI("carbstock-1", lat + step, lng, Symbol.POI.Types.FOOD, "Riegel", description = "CarbStock Test", actionLabel = "Gegessen", actionIntent = POI_ACTION),
            Symbol.POI("carbstock-2", lat, lng + east, Symbol.POI.Types.FOOD, "Gel"),
            Symbol.POI("carbstock-3", lat - step, lng, Symbol.POI.Types.WATER, "Wasser"),
        )
        toRemove = emptyList()
        handler.removeCallbacks(removeSeenPoints)
        log("Kartenpunkte gesetzt")
        return map?.let { it.onNext(ShowSymbols(points)); "3 Punkte gesetzt. Sieh auf der Karte nach." }
            ?: "Vorgemerkt. Öffne die Karte, dann erscheinen die 3 Punkte."
    }

    /**
     * Removing only proves something when the points were seen before: with the map closed it waits until the map is
     * open again and then removes them in front of the rider.
     */
    fun hidePoints(): String {
        if (points.isEmpty()) return "Es sind keine Punkte gesetzt."
        toRemove = points.map { it.id }
        val m = map
        if (m == null) {
            log("Kartenpunkte: Entfernen vorgemerkt")
            return "Öffne die Karte und sieh zu: Die Punkte erscheinen und verschwinden nach 10 Sekunden."
        }
        remove(m)
        return "Entfernen gesendet. Sind die Punkte auf der Karte weg?"
    }

    private fun remove(m: Emitter<MapEffect>) {
        m.onNext(HideSymbols(toRemove))
        toRemove = emptyList()
        points = emptyList()
        log("Kartenpunkte: Entfernen gesendet. Sind sie weg?")
    }

    fun prove(probe: Probe) {
        if (probe.name !in prefs.proven) prefs.proven = prefs.proven + probe.name
    }

    fun proven(probe: Probe) = probe.onDevice || probe.name in prefs.proven

    fun log(text: String) {
        Log.i("CarbStock", text)
        val line = SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(Date()) + "  " + text
        prefs.log = (sequenceOf(line) + prefs.log.lineSequence().filter { it.isNotEmpty() }).take(LOG_LINES).joinToString("\n")
        changed()
    }

    /** Emptying the log keeps it once, so that a slip of the finger does not lose the results. */
    fun clearLog() {
        if (prefs.log.isEmpty()) return
        prefs.cleared = prefs.log
        prefs.log = ""
    }

    fun restoreLog() {
        prefs.log = listOf(prefs.log, prefs.cleared).filter { it.isNotEmpty() }.joinToString("\n")
        prefs.cleared = ""
    }

    fun changed() { handler.post { onChange?.invoke() } }
}
