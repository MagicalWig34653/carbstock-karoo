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

enum class Ride { IDLE, RECORDING, PAUSED, PAUSED_AUTO }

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
    var route = "keine"
        private set
    var location: Pair<Double, Double>? = null
    /** Counts pauses and laps, so that a question can tell whether its keys caused one. */
    var disturbances = 0
        private set

    /** The map page of the Karoo, while it is open. */
    var map: Emitter<MapEffect>? = null
        set(v) { field = v; if (points.isNotEmpty()) v?.onNext(ShowSymbols(points)) }
    private var points = emptyList<Symbol.POI>()

    /** Set by the question page when it really is on the screen. */
    var questionShownAt = 0L
    var questionOpen = false
    private var askedAt = 0L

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
        karoo.addConsumer { lap: Lap -> lap(lap.number, lap.trigger) }
        karoo.addConsumer { at: OnLocationChanged -> location = at.lat to at.lng; changed() }
        karoo.addConsumer { nav: OnNavigationState ->
            val now = when (val s = nav.state) {
                is OnNavigationState.NavigationState.NavigatingRoute -> "Route, ${(s.routeDistance / 100).toInt() / 10.0} km"
                is OnNavigationState.NavigationState.NavigatingToDestination -> "Ziel"
                else -> "keine"
            }
            if (now != route) { route = now; log("Navigation: $now") }
        }
        stream(DataType.Type.SPEED) { speedMps = it[DataType.Field.SPEED] }
        stream(DataType.Type.POWER) { power = it[DataType.Field.POWER] }
        stream(DataType.Type.CALORIES) {
            val v = it[DataType.Field.CALORIES]
            if (calories == null && v != null) log("Kalorien vom Karoo: ja, Leistung ${if (power == null) "ohne" else "mit"} Messer")
            calories = v
        }
        stream(DataType.Type.DISTANCE_TO_NEXT_TURN) { turnM = it[DataType.Field.DISTANCE_TO_NEXT_TURN] }
        stream(DataType.Type.DISTANCE_TO_DESTINATION) {
            val v = it[DataType.Field.ON_ROUTE]
            if (v != onRoute) log("Auf der Route (ON_ROUTE): ${v ?: "kein Wert"}")
            onRoute = v
        }
    }

    private fun stream(type: String, take: (Map<String, Double>) -> Unit) {
        karoo.addConsumer(OnStreamState.StartStreaming(type)) { e: OnStreamState ->
            take((e.state as? StreamState.Streaming)?.dataPoint?.values ?: emptyMap())
            changed()
        }
    }

    fun rideState(now: Ride) {
        if (now == ride) return
        val before = ride
        ride = now
        // the auto pause of a standing bike is not caused by a key
        if (now == Ride.PAUSED) disturbances++
        log("Fahrt: " + when (now) { Ride.IDLE -> "beendet"; Ride.RECORDING -> "läuft"; Ride.PAUSED -> "pausiert"; Ride.PAUSED_AUTO -> "pausiert (Auto-Pause)" })
        // the text has to be there before the page after the end of the ride comes up, so it is renewed at every pause
        if (now != Ride.RECORDING && before != Ride.IDLE) copyText()
        handler.removeCallbacks(everyMinute)
        if (now == Ride.RECORDING) handler.postDelayed(everyMinute, ASK_EVERY_MS)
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
        }.onSuccess { log("Text in der Zwischenablage (Fahrt: ${ride.name.lowercase()})") }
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
        log("Kartenpunkte gesetzt")
        return map?.let { it.onNext(ShowSymbols(points)); "3 Punkte gesetzt. Sieh auf der Karte nach." }
            ?: "Vorgemerkt. Öffne die Karte, dann erscheinen die 3 Punkte."
    }

    fun hidePoints(): String {
        val ids = points.map { it.id }
        points = emptyList()
        val m = map ?: return "Die Karte ist nicht offen."
        m.onNext(HideSymbols(ids))
        log("Kartenpunkte entfernt (HideSymbols)")
        return "Entfernen gesendet. Sind die Punkte auf der Karte weg?"
    }

    fun log(text: String) {
        Log.i("CarbStock", text)
        val line = SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(Date()) + "  " + text
        prefs.log = (sequenceOf(line) + prefs.log.lineSequence().filter { it.isNotEmpty() }).take(LOG_LINES).joinToString("\n")
        changed()
    }

    fun changed() { handler.post { onChange?.invoke() } }
}
