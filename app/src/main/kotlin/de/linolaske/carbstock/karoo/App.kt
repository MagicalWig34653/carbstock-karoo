package de.linolaske.carbstock.karoo

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import carbstock.core.Held
import carbstock.core.PauseCheck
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

const val PASTE_TEXT = "Gegessen und getrunken: 310 von 320 g Carbs, 78 g je Stunde, 1.900 mg Natrium (CarbStock Test)"
const val POI_ACTION = "de.linolaske.carbstock.karoo.POI"
private const val LOG_LINES = 200
private const val ASK_EVERY_MS = 60_000L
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

enum class Ride(val label: String) {
    IDLE("beendet"), RECORDING("läuft"), PAUSED("pausiert"), PAUSED_AUTO("pausiert (Auto-Pause)")
}

/** Where a question came from. */
enum class Source { BUTTON, DELAYED, AUTOMATIC, FIELD }

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("carbstock", Context.MODE_PRIVATE)
    /** The drink question opens by itself during a ride. Off until somebody wants to try it: a test app must not surprise. */
    var askByItself: Boolean
        get() = p.getBoolean("ask", false)
        set(v) { p.edit().putBoolean("ask", v).apply() }
    var holdBack: Boolean
        get() = p.getBoolean("holdBack", true)
        set(v) { p.edit().putBoolean("holdBack", v).apply() }
    var searchUpdates: Boolean
        get() = p.getBoolean("updates", true)
        set(v) { p.edit().putBoolean("updates", v).apply() }
    var manifest: String?
        get() = p.getString("manifestText", null)
        set(v) { p.edit().putString("manifestText", v).apply() }
    var manifestAt: Long
        get() = p.getLong("manifestAt", 0)
        set(v) { p.edit().putLong("manifestAt", v).apply() }
    var cleared: String
        get() = p.getString("cleared", "")!!
        set(v) { p.edit().putString("cleared", v).apply() }
    /** What the probes found out, newest first, one line each. */
    var log: String
        get() = p.getString("log", "")!!
        set(v) { p.edit().putString("log", v).apply() }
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

    var ride = Ride.IDLE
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

    /** Subscriptions that only exist while they are needed: during a ride or while the page is open. */
    private val consumers = mutableListOf<String>()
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

    private val everyMinute = object : Runnable {
        override fun run() {
            automaticQuestion()
            handler.postDelayed(this, ASK_EVERY_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        updates = Updates(this)
        karoo = KarooSystemService(this)
        karoo.connect { connected -> log("Karoo verbunden: ${if (connected) "ja" else "nein"}") }
        karoo.addConsumer { state: RideState ->
            rideState(when (state) {
                is RideState.Idle -> Ride.IDLE
                is RideState.Recording -> Ride.RECORDING
                is RideState.Paused -> if (state.auto) Ride.PAUSED_AUTO else Ride.PAUSED
            })
        }
    }

    /** Ride time, navigation and the data streams cost power, so nothing runs without a ride or an open page. */
    private fun listen() {
        val needed = pageOpen || ride != Ride.IDLE
        if (needed == consumers.isNotEmpty()) return
        if (!needed) {
            consumers.forEach(karoo::removeConsumer)
            consumers.clear()
            return
        }
        consumers += karoo.addConsumer { lap: Lap -> lap(lap.number, lap.trigger) }
        consumers += karoo.addConsumer { at: OnLocationChanged -> location = at.lat to at.lng; changed() }
        consumers += karoo.addConsumer { nav: OnNavigationState ->
            val now = when (val s = nav.state) {
                is OnNavigationState.NavigationState.NavigatingRoute -> "Route, ${(s.routeDistance / 100).toInt() / 10.0} km"
                is OnNavigationState.NavigationState.NavigatingToDestination -> "Ziel"
                else -> "keine"
            }
            if (now != route) { route = now; log("Navigation: $now") }
        }
        for (type in STREAMS.keys) consumers += karoo.addConsumer(OnStreamState.StartStreaming(type)) { e: OnStreamState ->
            onStream(type, (e.state as? StreamState.Streaming)?.dataPoint?.values ?: emptyMap())
        }
    }

    /** One update of a data stream; an empty map means the Karoo has no value. */
    fun onStream(type: String, values: Map<String, Double>) {
        if (ride != Ride.IDLE && values.isNotEmpty()) received.merge(type, 1, Int::plus)
        when (type) {
            DataType.Type.SPEED -> speedMps = values[DataType.Field.SPEED]
            DataType.Type.POWER -> power = values[DataType.Field.POWER]
            DataType.Type.CALORIES -> {
                val v = values[DataType.Field.CALORIES]
                if (calories == null && v != null) log("Kalorien vom Karoo: ja, Leistung ${if (power == null) "ohne" else "mit"} Messer")
                calories = v
            }
            DataType.Type.DISTANCE_TO_NEXT_TURN -> turnM = values[DataType.Field.DISTANCE_TO_NEXT_TURN]
            DataType.Type.DISTANCE_TO_DESTINATION -> {
                val v = values[DataType.Field.ON_ROUTE]
                if (v != onRoute) log("Auf der Route: " + when (v) { null -> "kein Wert"; 0.0 -> "nein"; else -> "ja" })
                onRoute = v
            }
            DataType.Type.ELAPSED_TIME -> {
                rideTime = values[DataType.Field.ELAPSED_TIME]
                rideTime?.let { withoutRoute("Fahrzeit", "Rohwert ${number(it)}") }
            }
            DataType.Type.ELEVATION_GRADE -> {
                grade = values[DataType.Field.ELEVATION_GRADE]
                grade?.let { withoutRoute("Steigung", "${number(it)} %") }
            }
        }
        changed()
    }

    private fun withoutRoute(what: String, value: String) {
        if (ride != Ride.IDLE && route == "keine" && seenWithoutRoute.add(what))
            log("Ohne geladene Route: $what kommt an ($value)")
    }

    fun rideState(now: Ride) {
        if (now == ride) return
        val before = ride
        ride = now
        listen()
        if (before == Ride.IDLE) {
            rideStartedAt = SystemClock.elapsedRealtime()
            received.clear()
            seenWithoutRoute.clear()
        }
        pauseProbe(before, now)
        if (now == Ride.IDLE) summarize()
        // the auto pause of a standing bike is not caused by a key
        if (now == Ride.PAUSED) disturbances++
        log("Fahrt: ${now.label}")
        // the text has to be there before the page after the end of the ride comes up, so it is renewed at every pause
        if (now != Ride.RECORDING && before != Ride.IDLE) copyText()
        schedule()
        changed()
    }

    private fun schedule() {
        handler.removeCallbacks(everyMinute)
        if (ride == Ride.RECORDING && prefs.askByItself) handler.postDelayed(everyMinute, ASK_EVERY_MS)
    }

    val timerRunning get() = handler.hasCallbacks(everyMinute)

    fun askByItself(on: Boolean) {
        prefs.askByItself = on
        schedule()
    }

    private fun pauseProbe(before: Ride, now: Ride) {
        val paused = now == Ride.PAUSED || now == Ride.PAUSED_AUTO
        if (paused && before == Ride.RECORDING) {
            pausedAt = SystemClock.elapsedRealtime()
            timeInPause = null
            handler.postDelayed(readInPause, PAUSE_SETTLED_MS)
        }
        if (paused) return
        handler.removeCallbacks(readInPause)
        if (now != Ride.RECORDING || before == Ride.IDLE) return
        val auto = if (before == Ride.PAUSED_AUTO) "Auto-Pause" else "Pause"
        log(when (checkPause(timeInPause, rideTime, SystemClock.elapsedRealtime() - pausedAt)) {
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
    fun fieldShown(emitter: Emitter<*>) {
        log("Feld angemeldet")
        emitter.setCancellable { log("Feld abgemeldet") }
    }

    /** Does a hint arrive on time with a dark screen? Nothing keeps the Karoo awake for it. */
    fun alertLater(ms: Long) {
        val from = SystemClock.elapsedRealtime()
        handler.postDelayed({
            val after = Math.round((SystemClock.elapsedRealtime() - from) / 1000.0)
            val sent = alert("CarbStock Test", "Siehst du diesen Hinweis?")
            log((if (sent) "Hinweis gesendet" else "Hinweis: keine Verbindung zum Karoo") + " (nach $after s statt ${ms / 1000} s)")
        }, ms)
    }

    fun lap(number: Int, trigger: String) {
        disturbances++
        log("Runde $number ($trigger)")
    }

    fun automaticQuestion() {
        if (!prefs.askByItself || ride != Ride.RECORDING || questionOpen) return
        val held = if (prefs.holdBack) heldBack(speedMps, turnM) else null
        if (held != null) {
            log("Trinkfrage zurückgehalten: " + if (held == Held.STANDING) "du stehst" else "kurz vor dem Abbiegen")
            return
        }
        ask(Source.AUTOMATIC)
    }

    /** Opens the question from wherever we are and writes down when Android or the Karoo did not let it. */
    fun ask(source: Source) {
        askedAt = SystemClock.elapsedRealtime()
        val asked = askedAt
        startActivity(Intent(this, QuestionActivity::class.java)
            .putExtra("source", source.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        handler.postDelayed({
            if (questionShownAt >= asked) return@postDelayed
            val allowed = if (Settings.canDrawOverlays(this)) "mit" else "ohne"
            log("Trinkfrage ging NICHT von selbst auf ($allowed Erlaubnis „Über anderen Apps“)")
            alert("Trinken?", "Die Frage durfte nicht aufgehen. Tippe auf das Feld CarbStock Test.")
        }, OPEN_WITHIN_MS)
    }

    fun alert(title: String, detail: String): Boolean = karoo.dispatch(InRideAlert(
        id = "carbstock", icon = R.drawable.ic_carbstock, title = title, detail = detail, autoDismissMs = 8_000,
        backgroundColor = R.color.card, textColor = R.color.ink,
    ))

    fun copyText() {
        runCatching {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("CarbStock", PASTE_TEXT))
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
