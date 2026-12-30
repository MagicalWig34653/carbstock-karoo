package de.linolaske.carbstock.karoo

import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import carbstock.core.Board
import carbstock.core.Field
import carbstock.core.FieldContent
import carbstock.core.FuelPlan
import carbstock.core.LogKind
import carbstock.core.PlanItemKind
import carbstock.core.Ride
import carbstock.core.content
import io.hammerhead.karooext.models.DataType
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** The six data fields with the sample plan in the emulator: every size, every state, confirming, and the power limits. */
@RunWith(AndroidJUnit4::class)
class FieldsE2eTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app get() = context.applicationContext as App
    private val fuel get() = app.fuel
    private val theme get() = InstrumentationRegistry.getArguments().getString("theme") ?: "light"

    /** Half and full width, a quarter and half the height of the Karoo screen, and sizes between them. */
    private val sizes = listOf(
        238 to 130, 238 to 190, 238 to 260, 238 to 390, 238 to 780,
        300 to 200, 478 to 130, 478 to 190, 478 to 260, 478 to 390, 478 to 780,
    )

    @Before fun fresh() = onMain {
        resumed()?.finish()
        app.rideState(RideStatus.IDLE)
        app.prefs.log = ""
        app.prefs.proven = emptySet()
        app.prefs.askByItself = false
        app.prefs.holdBack = true
        app.speedMps = null
        app.turnM = null
        fuel.loadSample()
    }

    @After fun end() = onMain {
        resumed()?.finish()
        app.rideState(RideStatus.IDLE)
        fuel.removePlan()
        app.prefs.askByItself = true
    }

    private fun start() = onMain { app.rideState(RideStatus.RECORDING) }
    private fun minute(m: Int) = onMain { app.onStream(DataType.Type.ELAPSED_TIME, mapOf(DataType.Field.ELAPSED_TIME to m * 60_000.0)) }
    private fun log() = app.prefs.log

    @Test fun everyFieldInEverySizeShowsEverythingUncut() {
        val boards = boards()
        for ((state, board) in boards) for (field in Field.entries) {
            val shown = content(field, board)
            assertTrue(shown.spoken.isNotBlank(), "$field $state has no text to read out")
            for ((w, h) in sizes) check(shown, w, h, "$field $state ${w}x$h")
        }
        for (field in Field.entries) sheet(field, boards)
    }

    /** The widest things a field can ever have to show. */
    @Test fun threeDigitAmountsAndTwoDigitMinutesFit() {
        val base = content(Field.CARBS, Board.Riding(Ride(plan()), false))
        val big = base.copy(value = "888", subtitle = "von 999 g", perHour = "188 g", fill = 1.0, marker = 1.0, paused = true)
        val sodium = base.copy(field = Field.SODIUM, value = "18.888", title = "Natrium mind.", subtitle = "von 19.999 mg", perHour = "1.888 mg")
        val next = content(Field.NEXT, Board.Riding(Ride(plan()), true))
        val long = next.copy(value = "188", unit = "min", title = "Waldfrucht-Gel mit Koffein extra", subtitle = "120 g Carbs · Koffein")
        for ((w, h) in sizes) for ((name, c) in listOf("carbs" to big, "sodium" to sodium, "next" to long, "minutes" to next.copy(value = "88")))
            check(c, w, h, "$name ${w}x$h")
        val list = content(Field.PLAN, Board.Riding(Ride(plan()), false))
        val wordy = list.copy(rows = list.rows.map { it.copy(name = "Waldfrucht-Gel mit Koffein extra", value = "188 min") })
        for ((w, h) in sizes) check(wordy, w, h, "long list ${w}x$h")
    }

    private fun check(c: FieldContent, w: Int, h: Int, what: String) {
        val drawn = drawField(context, c, w, h)
        val inside = RectF(0f, 0f, w.toFloat(), h.toFloat())
        assertTrue(drawn.parts.isNotEmpty(), "$what draws nothing")
        for (part in drawn.parts) {
            assertTrue(inside.contains(part.box), "$what: ${part.what} is cut off at ${part.box}")
            val least = 11 * context.resources.displayMetrics.density
            if (part.textPx != null) assertTrue(part.textPx >= least, "$what: ${part.what} is only ${part.textPx} px high")
            assertTrue(!part.what.endsWith("…"), "$what: shortened to ${part.what}")
        }
        for ((i, a) in drawn.parts.withIndex()) for (b in drawn.parts.drop(i + 1))
            assertTrue(!RectF.intersects(a.box, b.box), "$what: ${a.what} runs into ${b.what}")
    }

    @Test fun theRidePageShowsAllStates() {
        ridePage("open", withRide = 12)
        ridePage("due", withRide = 25)
        onMain { app.rideState(RideStatus.PAUSED) }
        ridePage("pause", withRide = null)
        onMain { app.rideState(RideStatus.IDLE); app.rideState(RideStatus.RECORDING) }
        minute(235)
        onMain { while (true) { val open = fuel.ride?.open()?.firstOrNull() ?: break; fuel.act { it.skip(open.item.id) } } }
        ridePage("done", withRide = null)
        onMain { app.rideState(RideStatus.IDLE); fuel.removePlan() }
        ridePage("no-plan", withRide = null)
        onMain { fuel.load(planText().replace("\"formatVersion\": 1", "\"formatVersion\": 2")) }
        ridePage("unknown-version", withRide = null)
        // with a route: the place ahead is counted in kilometres
        onMain { fuel.load(context.assets.open("sample-plan.json").bufferedReader().readText().replace("\"builtWithRoute\": false", "\"builtWithRoute\": true")) }
        start()
        onMain { app.navigation(60_000.0, reversed = false); fuel.position(toDestinationM = 52_000.0, onRoute = 1.0) }
        ridePage("route", withRide = 20)
        assertTrue(hostTexts().any { "Kilometern" in it }, hostTexts().joinToString())
    }

    @Test fun theButtonOnTheLargeFieldConfirmsAndLaterMovesOn() {
        start()
        minute(25)
        host(Field.EAT, 478, 390)
        val carbs = content(Field.CARBS, fuel.board).value
        tapHost("Später")
        waitFor { fuel.ride!!.log.any { it.kind == LogKind.POSTPONED } }
        minute(36)
        waitFor { hostTexts().any { "jetzt" in it } }
        shot("large-due")
        tapHost("Gegessen")
        waitFor { fuel.ride!!.log.any { it.kind == LogKind.EATEN } }
        assertNotEquals(carbs, content(Field.CARBS, fuel.board).value)
    }

    @Test fun tappingAFieldOpensThePageToConfirmSwapAndReportTheBottle() {
        start()
        minute(25)
        host(Field.EAT, 238, 190)
        tapHost("Bestätigen und tauschen")
        waitFor { find("Jetzt dran") != null }
        shot("confirm-page")
        tap("Aus der Reserve")
        waitFor { fuel.ride!!.log.any { it.kind == LogKind.SWAPPED } }
        scrollTo("Jetzt dran")
        shot("swapped")
        scrollTo("Vertippt?")
        shot("swapped-undo")
        // taking the swap back brings the planned gel back
        tap("Rückgängig")
        waitFor { fuel.ride!!.log.last().kind == LogKind.RETRACTED }
        waitFor { find("Orangen-Gel") != null }
        scrollTo("Jetzt dran")
        shot("undone")
        tap("Gegessen")
        waitFor { fuel.ride!!.log.any { it.kind == LogKind.EATEN } }
        tap("Rückgängig")
        waitFor { fuel.ride!!.log.last().kind == LogKind.RETRACTED }
        scrollTo("Flaschen")
        tap("½")
        waitFor { fuel.ride!!.log.any { it.kind == LogKind.LEVEL } }
        shot("confirm-page-bottle")
        tap("Aufgefüllt")
        waitFor { fuel.ride!!.log.any { it.kind == LogKind.REFILLED } }
        scrollTo("Zusätzlich")
        tap("Zusätzlich: ")
        waitFor { fuel.ride!!.log.any { it.kind == LogKind.EATEN && it.itemId == null } }
    }

    @Test fun aDueItemHintsOnceAndAsksWhenAllowed() {
        start()
        minute(15)
        assertEquals(1, Regex("Fällig: ").findAll(log()).count(), log())
        minute(16)
        assertEquals(1, Regex("Fällig: ").findAll(log()).count())
        // without the permission the hint points to the field
        assertTrue("tippe auf ein CarbStock-Feld" in log(), log())
        shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        try {
            onMain { app.prefs.askByItself = true; app.speedMps = 7.0 }
            host("next:478x190,eat:238x190,drink:238x190,carbs:238x190,sodium:238x190")
            minute(25)
            waitFor { find("Gegessen?") != null }
            SystemClock.sleep(1100)
            shot("question-food")
            // the product is never broken inside a word
            val name = find("Orangen-Gel")!!
            onMain {
                val lines = name.layout
                for (line in 1 until lines.lineCount) assertTrue(name.text[lines.getLineStart(line) - 1] in " -", "broken inside a word: ${name.text}")
            }
            // minus and plus change the product here, and say so to the eye and to the ear
            assertTrue(says("Produkt"), "no word for what the keys do")
            assertTrue("Nächstes Produkt aus der Reserve" in hostTexts(), hostTexts().joinToString())
            assertTrue(hostTexts().none { "Schluck" in it }, hostTexts().joinToString())
            tap("›")
            SystemClock.sleep(300)
            tap("Ja")
            waitFor { fuel.ride!!.log.any { it.kind == LogKind.EATEN } }
            waitFor { "Frage zum Essen: Ja, ${fuel.ride!!.log.last().product!!.name}" in log() }
            assertTrue("Schluck" !in log().lineSequence().first { "Frage zum Essen: Ja" in it }, log())
        } finally {
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW default")
        }
    }

    @Test fun theTextAndTheLogSurviveAPauseAndARestart() {
        start()
        minute(25)
        onMain { fuel.act { it.confirm(it.next()!!.item.id) } }
        onMain { app.rideState(RideStatus.PAUSED) }
        var clip = ""
        open()
        onMain { clip = context.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString() }
        assertTrue(clip.startsWith("Gegessen und getrunken: "), clip)
        val before = fuel.ride!!.log
        // the app is killed and comes back during the ride
        onMain { fuel.restore() }
        assertEquals(before, fuel.ride!!.log)
    }

    /** 7.1: one calculation a minute, at most one picture a minute per field, writing only when something happens. */
    @Test fun aFourHourRideStaysUnderTheLimits() {
        var draws = IntArray(Field.entries.size)
        // what really reaches the storage, seen from outside: the settings and the app's files
        val stored = mutableListOf<String>()
        val watcher = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key -> synchronized(stored) { stored += key ?: "all" } }
        val settings = context.getSharedPreferences("carbstock", android.content.Context.MODE_PRIVATE)
        val files = object : android.os.FileObserver(context.filesDir, CLOSE_WRITE or MOVED_TO) {
            override fun onEvent(event: Int, path: String?) { synchronized(stored) { stored += path ?: "file" } }
        }
        shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        try {
            onMain {
                app.rideState(RideStatus.RECORDING)
                // standing all the way, so that the question is held back every minute
                app.prefs.askByItself = true
                app.speedMps = 0.0
                Field.entries.forEachIndexed { i, field -> fuel.show(field, 238, 190) { draws[i]++ } }
                fuel.counters.reset()
                draws = IntArray(Field.entries.size)
                settings.registerOnSharedPreferenceChangeListener(watcher)
                files.startWatching()
                for (second in 1..4 * 3600)
                    app.onStream(DataType.Type.ELAPSED_TIME, mapOf(DataType.Field.ELAPSED_TIME to second * 1000.0))
            }
            SystemClock.sleep(1000)
            assertTrue(fuel.counters.wakeups <= 241, "calculations: ${fuel.counters.wakeups}")
            assertTrue(draws.all { it <= 241 }, "pictures per field: ${draws.toList()}")
            val seen = synchronized(stored) { stored.toList() }
            assertTrue(seen.size <= fuel.counters.writes, "counted ${fuel.counters.writes} writes, but saw ${seen.groupingBy { it }.eachCount()}")
            // two for every item that falls due (its hint, and once that the question waits), nothing by the clock
            assertTrue(fuel.counters.writes <= 60, "writes: ${fuel.counters.writes} ${seen.groupingBy { it }.eachCount()}")
            val before = fuel.counters.writes
            onMain { fuel.act { it.extra(it.reserve().first().id) } }
            assertTrue(fuel.counters.writes > before, "a tap is stored")
        } finally {
            settings.unregisterOnSharedPreferenceChangeListener(watcher)
            files.stopWatching()
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW default")
            onMain { fuel.hideAll() }
        }
    }

    @Test fun onlyTheStreamsThePlanNeedsAndNoneAfterTheRide() {
        onMain { fuel.removePlan(); app.rideState(RideStatus.RECORDING) }
        assertEquals(emptySet(), app.subscriptions, "without a plan nothing runs")
        onMain { app.rideState(RideStatus.IDLE); fuel.loadSample(); app.rideState(RideStatus.RECORDING) }
        assertEquals(setOf("lap", DataType.Type.ELAPSED_TIME), app.subscriptions)
        shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW default")
        onMain { app.askByItself(true) }
        assertEquals(setOf("lap", DataType.Type.ELAPSED_TIME), app.subscriptions, "a question that may never open needs no speed")
        shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        try {
            onMain { app.askByItself(true) }
            assertEquals(setOf("lap", DataType.Type.ELAPSED_TIME, DataType.Type.SPEED, DataType.Type.DISTANCE_TO_NEXT_TURN), app.subscriptions)
        } finally {
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW default")
        }
        onMain { app.rideState(RideStatus.IDLE) }
        assertEquals(emptySet(), app.subscriptions, "after the ride")
    }

    @Test fun theSetupStepAndTheProbeResultsStandAtTheTop() {
        open()
        waitFor { find("Einrichtung") != null }
        waitFor { find("Damit CarbStock während der Fahrt von selbst fragen darf.") != null }
        assertTrue(says("belegt · Frage geht in der Fahrt von selbst auf"))
        for (probe in Probe.entries.filter { !it.onDevice }) assertTrue(says("offen · ${probe.label}"), probe.label)
        shot("page-setup")
        scrollTo("Proben am Karoo")
        shot("page-probes")
    }

    @Test fun theItemOfTheTappedFieldComesFirst() {
        start()
        minute(25)
        for ((field, first, picture) in listOf(Triple(Field.EAT, "Gegessen", "tapped-eat"), Triple(Field.DRINK, "Getrunken", "tapped-drink"), Triple(Field.EAT, "Gegessen", null))) {
            host(field, 238, 190)
            tapHost("Bestätigen und tauschen")
            waitFor { find("Jetzt dran") != null && firstConfirm() == first }
            if (picture != null) shot(picture)
        }
    }

    private fun firstConfirm() = hostViews().filterIsInstance<TextView>().map { it.text.toString() }.firstOrNull { it == "Gegessen" || it == "Getrunken" }

    @Test fun theOpenPageCountsDownWithTheRide() {
        start()
        minute(20)
        host(Field.EAT, 238, 190)
        tapHost("Bestätigen und tauschen")
        waitFor { find("In 5 min") != null }
        minute(22)
        waitFor { find("In 3 min") != null }
    }

    /** As in the approved sketch: a pouch with a black middle, unlike the light bottle. */
    @Test fun theGelIsAPouchNotASecondBottle() {
        val gel = drawField(context, content(Field.EAT, Board.Riding(Ride(plan()), false)), 238, 390)
        val sign = gel.parts.first { it.what == "Zeichen" }.box
        val middle = gel.bitmap.getPixel((sign.left + sign.width() * 0.36f).toInt(), (sign.top + sign.height() * 0.42f).toInt())
        assertTrue(luminance(middle) < 0.05, "the middle of the gel is not dark: ${Integer.toHexString(middle)}")
    }

    /** WCAG 1.4.11: what is filled and what is not differ at least 3 : 1. */
    @Test fun barsAndBottleLevelsCanBeRead() {
        val carbs = content(Field.CARBS, Board.Riding(Ride(plan()), false)).copy(fill = 0.5, marker = null)
        val amount = drawField(context, carbs, 478, 190)
        val bar = amount.parts.first { it.what == "Balken" }.box
        fun at(x: Float) = amount.bitmap.getPixel(x.toInt(), bar.centerY().toInt())
        val filled = contrast(at(bar.left + bar.width() * 0.25f), at(bar.left + bar.width() * 0.75f))
        assertTrue(filled >= 3, "bar: $filled")
        // half full and full: a full bottle must not look like an empty one
        for (level in listOf(0.5, 1.0)) for (minute in listOf(3, 25)) {
            val drink = content(Field.DRINK, Board.Riding(bottleAt(level, minute), false))
            val drawn = drawField(context, drink, 238, 390)
            val sign = drawn.parts.first { it.what == "Zeichen" }.box
            // down the middle of the bottle, around the surface of the drink
            val column = (26..76).map { drawn.bitmap.getPixel(sign.centerX().toInt(), (sign.top + sign.height() * it / 100).toInt()) }
            val best = column.maxOf { a -> contrast(a, column.last()) }
            assertTrue(best >= 3, "level $level at minute $minute (${drink.state}): $best")
        }
    }

    private fun bottleAt(level: Double, minute: Int) = Ride(plan()).also { it.minute = minute; it.level("bottle-1", level) }

    private fun luminance(color: Int) = android.graphics.Color.luminance(color).toDouble()
    private fun contrast(a: Int, b: Int) = (maxOf(luminance(a), luminance(b)) + 0.05) / (minOf(luminance(a), luminance(b)) + 0.05)

    /** Pictures of what the sample plan's first hours do not show: capsule, caffeine, half bottle, filled bar, long names. */
    @Test fun theSignsLevelsAndLongNamesArePictured() {
        fun ride(minute: Int, then: (Ride) -> Unit) = Board.Riding(Ride(plan()).also { it.minute = minute; then(it) }, false)
        fun only(ride: Ride, id: String) {
            while (true) { val other = ride.open().firstOrNull { it.item.id != id && it.item.kind == PlanItemKind.EAT } ?: break; ride.skip(other.item.id) }
        }
        val salted = Board.Riding(taken(105, 104), false)
        val long = Board.Riding(Ride(FuelPlan.decode(planText().replace("Orangen-Gel", "Waldfrucht-Gel mit Koffein extra"))).also { it.minute = 25 }, false)
        val cells = listOf(
            "Kapsel" to content(Field.EAT, ride(90) { only(it, "i4") }),
            "Koffein" to content(Field.EAT, ride(120) { only(it, "i5") }),
            "Flasche halb" to content(Field.DRINK, ride(3) { it.level("bottle-1", 0.5) }),
            "Flasche halb, Jetzt" to content(Field.DRINK, ride(25) { it.level("bottle-1", 0.5) }),
            "Natrium gefüllt" to content(Field.SODIUM, salted),
            "Carbs gefüllt" to content(Field.CARBS, salted),
            "Langer Name" to content(Field.EAT, long),
            "Langer Name im Plan" to content(Field.PLAN, long),
        )
        val picture = Bitmap.createBitmap(736, cells.size * 444 + 234, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(picture)
        canvas.drawColor(if (theme == "dark") 0xff3a3a40.toInt() else 0xff9aa0a8.toInt())
        val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 26f; color = if (theme == "dark") -1 else -16777216 }
        cells.forEachIndexed { i, (name, c) ->
            val y = i * 444f
            canvas.drawText(name, 10f, y + 32, text)
            canvas.drawBitmap(drawField(context, c, 238, 390).bitmap, 10f, y + 44, null)
            canvas.drawBitmap(drawField(context, c, 478, 390).bitmap, 254f, y + 44, null)
        }
        val below = cells.size * 444f
        canvas.drawText("Langer Name, breites Feld", 10f, below + 32, text)
        canvas.drawBitmap(drawField(context, content(Field.EAT, long), 478, 190).bitmap, 10f, below + 44, null)
        save(picture, "signs")
    }

    // --- states and pictures

    private fun planText() = context.assets.open("sample-plan.json").bufferedReader().readText()
    private fun plan() = FuelPlan.decode(planText())

    /** A ride at [minute] on which everything due up to [until] was eaten and drunk. */
    private fun taken(minute: Int, until: Int) = Ride(plan()).also { ride ->
        for (m in 0..until) {
            ride.minute = m
            ride.open().filter { it.due <= m && it.item.kind != PlanItemKind.WATER }.forEach { ride.confirm(it.item.id) }
        }
        ride.minute = minute
    }

    private fun boards(): List<Pair<String, Board>> {
        return listOf(
            "open" to Board.Riding(taken(80, 72), false),
            "due" to Board.Riding(taken(105, 99), false),
            "pause" to Board.Riding(taken(135, 125), true),
            "done" to Board.Riding(taken(239, 239).also { r -> while (true) r.skip(r.open().firstOrNull()?.item?.id ?: break) }, false),
            "no-plan" to Board.NoPlan,
            "unknown" to Board.UnknownVersion,
        )
    }

    /** One picture per field: all four sizes, a column per state. */
    private fun sheet(field: Field, boards: List<Pair<String, Board>>) {
        val cells = listOf(238 to 190, 478 to 190, 238 to 390, 478 to 390)
        val columns = boards.take(2) + boards.takeLast(4)
        val labels = listOf("klein", "breit", "hoch", "groß")
        val width = 130 + columns.size / 2 * 1000
        val rowHeights = listOf(230, 230, 430, 430)
        val picture = Bitmap.createBitmap(978 + 40, columns.size * (rowHeights.sum() - 0) / 1, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(picture)
        canvas.drawColor(if (theme == "dark") 0xff3a3a40.toInt() else 0xff9aa0a8.toInt())
        val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 26f; color = 0xff000000.toInt() or (if (theme == "dark") 0xffffff else 0) }
        var y = 0f
        for ((state, board) in columns) {
            val c = content(field, board)
            val names = mapOf("open" to "offen", "due" to "Jetzt", "done" to "Plan fertig", "no-plan" to "ohne Plan", "unknown" to "neuere Plan-Version", "pause" to "Pause")
            canvas.drawText("${field.label} · ${names[state]} · ${labels.joinToString(", ")}", 10f, y + 32, text)
            y += 44
            canvas.drawBitmap(drawField(context, c, 238, 190).bitmap, 10f, y, null)
            canvas.drawBitmap(drawField(context, c, 478, 190).bitmap, 268f, y, null)
            y += 200
            canvas.drawBitmap(drawField(context, c, 238, 390).bitmap, 10f, y, null)
            canvas.drawBitmap(drawField(context, c, 478, 390).bitmap, 268f, y, null)
            y += 410
        }
        save(Bitmap.createBitmap(picture, 0, 0, 756 + 10, y.toInt()), "sizes-${field.typeId}")
    }

    /** The stand-in ride page of the debug build with the fields as the extension builds them. */
    private fun ridePage(state: String, withRide: Int?) {
        if (withRide != null) {
            if (app.ride == RideStatus.IDLE) start()
            minute(withRide)
        }
        for ((page, fields) in listOf("a" to "next:478x190,eat:238x190,drink:238x190,carbs:238x190,sodium:238x190", "b" to "plan:238x390,next:238x390,carbs:478x190")) {
            host(fields)
            shot("ride-$state-$page")
            onMain { resumed()?.finish() }
        }
        host("next:478x190,eat:238x190,drink:238x190,carbs:238x190,sodium:238x190")
    }

    private fun host(field: Field, w: Int, h: Int) = host("${field.typeId}:${w}x$h")

    private fun host(fields: String) {
        context.startActivity(Intent().setClassName(context, "de.linolaske.carbstock.karoo.FieldHostActivity")
            .putExtra("fields", fields).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        waitFor { resumed()?.javaClass?.simpleName == "FieldHostActivity" }
        instrumentation.waitForIdleSync()
    }

    private fun all(view: View, into: MutableList<View> = mutableListOf()): List<View> {
        if (view.visibility != View.VISIBLE) return into
        into.add(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) all(view.getChildAt(i), into)
        return into
    }

    private fun hostViews(): List<View> {
        var views = emptyList<View>()
        onMain { resumed()?.let { views = all(it.window.decorView) } }
        return views
    }

    private fun hostTexts() = hostViews().mapNotNull { it.contentDescription?.toString() }

    private fun tapHost(description: String) {
        waitFor { hostViews().any { it.contentDescription?.startsWith(description) == true && it.hasOnClickListeners() } }
        val view = hostViews().first { it.contentDescription?.startsWith(description) == true && it.hasOnClickListeners() }
        onMain { view.performClick() }
        instrumentation.waitForIdleSync()
    }

    private fun find(text: String): TextView? = hostViews().filterIsInstance<TextView>().firstOrNull { it.text.startsWith(text) }

    private fun says(text: String) = hostViews().filterIsInstance<TextView>().any { text in it.text }

    private fun tap(text: String) {
        waitFor { find(text) != null }
        val view = find(text)!!
        onMain {
            var target: View = view
            while (!target.hasOnClickListeners()) target = target.parent as View
            target.performClick()
        }
        instrumentation.waitForIdleSync()
    }

    private fun scrollTo(text: String) {
        waitFor { find(text) != null }
        val view = find(text)!!
        onMain {
            var card: View = view.parent as View
            while (card.parent.parent !is android.widget.ScrollView) card = card.parent as View
            (card.parent.parent as android.widget.ScrollView).scrollTo(0, card.top)
        }
        SystemClock.sleep(600)
    }

    private fun open() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        waitFor { find("CarbStock") != null }
    }

    private fun shell(command: String) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun resumed(): Activity? {
        var activity: Activity? = null
        val read = Runnable { activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull() }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) read.run() else instrumentation.runOnMainSync(read)
        return activity
    }

    private fun waitFor(ms: Long = 8_000, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + ms
        while (!condition()) {
            if (SystemClock.elapsedRealtime() > until) { shot("failed"); fail("Not reached. Log:\n${log()}") }
            SystemClock.sleep(100)
        }
    }

    private fun save(picture: Bitmap, name: String) {
        val dir = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        File(dir, "$name-$theme.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shot(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(500)
        save(instrumentation.uiAutomation.takeScreenshot() ?: return, name)
    }
}
