package de.linolaske.carbstock.karoo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.provider.Settings
import carbstock.core.Board
import carbstock.core.Field
import carbstock.core.FieldContent
import carbstock.core.FuelPlan
import carbstock.core.Held
import carbstock.core.Open
import carbstock.core.PlanItemKind
import carbstock.core.Ride
import carbstock.core.RouteFit
import carbstock.core.UnknownFormatVersion
import carbstock.core.content
import carbstock.core.detailOf
import carbstock.core.fit
import carbstock.core.heldBack
import carbstock.core.json
import carbstock.core.parseLog
import carbstock.core.titleOf
import java.io.File

/** How often the app woke for the plan, drew a picture and wrote a file or setting (7.1: each has a fixed upper bound in the tests). */
class Counters {
    var wakeups = 0
    var draws = 0
    var writes = 0
    fun reset() {
        wakeups = 0
        draws = 0
        writes = 0
    }
}

/** One data field on a ride page: what it shows now, and how to hand it a new picture. */
class ShownField(val field: Field, val width: Int, val height: Int, val push: (FieldContent) -> Unit) {
    var drawn: FieldContent? = null
}

/**
 * The plan and the running ride. One calculation for all fields, made when a minute of riding time has passed or
 * something was tapped; there is no timer. Files: the plan, the plan of the running ride, and its log.
 */
class Fuel(private val app: App) {
    val counters get() = app.counters
    private val planFile = File(app.filesDir, "plan.json")
    private val ridePlanFile = File(app.filesDir, "ride-plan.json")
    private val logFile = File(app.filesDir, "ride-log.json")

    var plan: FuelPlan? = null
        private set
    var unknownVersion = false
        private set
    /** The ride along the plan; null without a plan. Before a ride it is the plan at minute 0. */
    var ride: Ride? = null
        private set

    private val shown = mutableListOf<ShownField>()
    private val hinted = HashSet<String>()
    private val asked = HashSet<String>()
    private var routeSaid = false
    private val held = HashSet<String>()
    private var routeMeters: Double? = null
    private var routeReversed = false

    private var screenWatch: BroadcastReceiver? = null

    val board: Board
        get() {
            val ride = ride ?: return if (unknownVersion) Board.UnknownVersion else Board.NoPlan
            return Board.Riding(ride, app.ride == RideStatus.PAUSED || app.ride == RideStatus.PAUSED_AUTO,
                active = app.ride != RideStatus.IDLE)
        }

    /** Reads what is on the device; also the way back after a restart in the middle of a ride. */
    fun restore() {
        val running = app.prefs.rideOpen
        val file = if (running && ridePlanFile.exists()) ridePlanFile else planFile
        unknownVersion = false
        plan = null
        ride = null
        if (file.exists()) try {
            plan = FuelPlan.decode(file.readText())
        } catch (e: UnknownFormatVersion) {
            unknownVersion = true
        } catch (e: IllegalArgumentException) {
            app.log("Plan nicht lesbar")
        }
        ride = plan?.let { p ->
            val log = if (running && logFile.exists()) runCatching { parseLog(logFile.readText()) }.getOrDefault(emptyList()) else emptyList()
            // until the Karoo sends the time again: the minute of the last pause or tap
            Ride(p, log).also { it.minute = if (running) maxOf(app.prefs.rideMinute, log.lastOrNull()?.minute ?: 0) else 0 }
        }
        publish()
    }

    /** Takes over a plan in the exchange format. A running ride keeps its own. */
    fun load(text: String) {
        planFile.writeText(text)
        counters.writes++
        if (app.ride == RideStatus.IDLE) restore()
        app.listen()
        app.changed()
    }

    fun loadSample() = load(app.assets.open("sample-plan.json").bufferedReader().readText())

    fun removePlan() {
        planFile.delete()
        if (app.ride == RideStatus.IDLE) restore()
        app.listen()
        app.changed()
    }

    fun rideStarted() {
        // a restart in the middle of a ride keeps the log; only a new ride begins an empty one
        if (!app.prefs.rideOpen) {
            logFile.delete()
            ridePlanFile.delete()
            if (planFile.exists()) {
                planFile.copyTo(ridePlanFile)
                counters.writes++
            }
            app.prefs.rideOpen = true
            app.prefs.rideMinute = 0
            hinted.clear()
            asked.clear()
            held.clear()
            routeSaid = false
        }
        restore()
    }

    fun rideEnded() {
        ride?.let { app.prefs.rideText = it.pasteText() }
        app.prefs.rideOpen = false
        restore()
    }

    /** A minute of riding time passed: the only regular calculation there is. */
    fun minute(minute: Int) {
        val ride = ride ?: return
        if (app.ride == RideStatus.IDLE || minute == ride.minute) return
        ride.minute = minute
        calculate()
        // an open page counts down with the ride
        app.changed()
    }

    /** Kept at events only (pause, resume), never by the clock. */
    fun saveMinute() {
        val minute = ride?.minute ?: return
        if (app.prefs.rideOpen && minute != app.prefs.rideMinute) app.prefs.rideMinute = minute
    }

    fun navigation(meters: Double?, reversed: Boolean) {
        routeMeters = meters
        routeReversed = reversed
        if (meters == null) ride?.meters = null
    }

    /** Where on the planned route the rider is; used at the next calculation, so that it never draws by itself. */
    fun position(toDestinationM: Double?, onRoute: Double?) {
        val ride = ride ?: return
        val route = routeMeters
        ride.meters = if (route != null && toDestinationM != null && onRoute != 0.0 &&
            ride.plan.fit(route, routeReversed) == RouteFit.FITS) (route - toDestinationM).coerceAtLeast(0.0) else null
    }

    /** Something was tapped: change the log, save it, and show it. */
    fun act(change: (Ride) -> Unit) {
        val ride = ride ?: return
        if (app.ride == RideStatus.IDLE) return
        val before = ride.log
        change(ride)
        if (ride.log == before) return
        logFile.writeText(ride.log.json())
        counters.writes++
        calculate()
        app.changed()
    }

    fun pasteText(): String? = if (app.ride != RideStatus.IDLE) ride?.pasteText() else app.prefs.rideText.ifEmpty { null }

    fun calculate() {
        counters.wakeups++
        publish()
        remind()
    }

    /** A new picture only for a field whose content changed, and never for a dark screen. */
    fun publish() {
        if (shown.isEmpty() || !app.getSystemService(PowerManager::class.java).isInteractive) return
        val board = board
        for (field in shown) {
            val now = content(field.field, board)
            if (now == field.drawn) continue
            field.drawn = now
            counters.draws++
            field.push(now)
        }
    }

    fun show(field: Field, width: Int, height: Int, push: (FieldContent) -> Unit): ShownField {
        val view = ShownField(field, width, height, push)
        shown += view
        if (screenWatch == null) {
            screenWatch = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = publish()
            }.also { app.registerReceiver(it, IntentFilter(Intent.ACTION_SCREEN_ON)) }
        }
        val now = content(field, board)
        view.drawn = now
        counters.draws++
        push(now)
        return view
    }

    fun hide(view: ShownField) {
        shown -= view
        if (shown.isEmpty()) {
            screenWatch?.let(app::unregisterReceiver)
            screenWatch = null
        }
    }

    fun hideAll() = shown.toList().forEach(::hide)

    private fun remind() {
        val ride = ride ?: return
        if (app.ride != RideStatus.RECORDING) return
        routeHint(ride)
        val due = ride.open().filter { it.isDue(ride.minute) }
        for (open in due) if (hinted.add(key(open))) hint(open)
        // each item is asked about once; food goes before the drink reminders, which come round again anyway
        val ask = due.filter { it.item.kind == PlanItemKind.EAT || it.item.kind == PlanItemKind.DRINK }
            .sortedBy { it.item.kind != PlanItemKind.EAT }.firstOrNull { key(it) !in asked } ?: return
        if (!app.prefs.askByItself || app.questionOpen || !Settings.canDrawOverlays(app)) return
        val reason = if (app.prefs.holdBack) heldBack(app.speedMps, app.turnM) else null
        if (reason != null) {
            // said once for each item, however long the reason lasts
            if (held.add(key(ask))) app.log("Frage zurückgehalten: " + if (reason == Held.STANDING) "du stehst" else "kurz vor dem Abbiegen")
            return
        }
        asked += key(ask)
        app.ask(Source.AUTOMATIC, ask.item.id)
    }

    private fun key(open: Open) = "${open.item.id}@${open.due}"

    private fun hint(open: Open) {
        val item = open.item
        val title = if (item.kind == PlanItemKind.WATER) "Jetzt nur Wasser trinken" else "Jetzt: ${titleOf(item)}"
        val detail = if (item.kind == PlanItemKind.WATER) "" else detailOf(item)
        val canAsk = app.prefs.askByItself && Settings.canDrawOverlays(app)
        val tap = if (canAsk || item.kind == PlanItemKind.WATER) "" else " · tippe auf ein CarbStock-Feld"
        app.log("Fällig: ${titleOf(item)}$tap")
        app.alert(title, (detail + tap).removePrefix(" · "))
    }

    private fun routeHint(ride: Ride) {
        if (routeSaid || !ride.plan.builtWithRoute) return
        val text = when (ride.plan.fit(routeMeters, routeReversed)) {
            RouteFit.NO_ROUTE -> "Keine Route geladen"
            RouteFit.OTHER_ROUTE -> "Die Route passt nicht zum Plan"
            else -> return
        }
        routeSaid = true
        app.log("$text: Der Plan läuft nach Fahrzeit")
        app.alert(text, "Der Plan läuft nach Fahrzeit.")
    }
}
