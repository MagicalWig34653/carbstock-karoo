package de.linolaske.carbstock.karoo

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.HideSymbols
import io.hammerhead.karooext.models.MapEffect
import io.hammerhead.karooext.models.ShowSymbols
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.ServerSocket
import java.net.URL
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/** Every probe of the test app, run in the emulator. The Karoo itself is missing there: its events are fed in. */
@RunWith(AndroidJUnit4::class)
class E2eTest {
    private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app get() = context.applicationContext as App
    private val theme get() = InstrumentationRegistry.getArguments().getString("theme") ?: "light"

    @Before fun fresh() {
        onMain {
            resumed()?.finish()
            app.rideState(RideStatus.IDLE)
            app.fuel.removePlan()
            app.speedMps = null
            app.location = null
            app.prefs.askByItself = false
            app.prefs.holdBack = true
            app.prefs.log = ""
        }
        SystemClock.sleep(500)
    }

    @Test fun thePageShowsEveryProbe() {
        open()
        for (title in listOf("Einrichtung", "Plan", "Proben am Karoo", "1 · Trinkfrage", "2 · Feld", "3 · Hinweis", "4 · Punkte", "5 · Text", "6 · Werte", "7 · Hotspot", "8 · Updates", "Protokoll"))
            waitFor { find(title) != null }
        shot("page")
        for ((title, name) in listOf("3 · Hinweis" to "page-map", "6 · Werte" to "page-values", "8 · Updates" to "page-updates")) {
            scrollTo(title)
            shot(name)
        }
    }

    @Test fun keysAnswerTheQuestionButNotInTheFirstSecond() {
        open()
        tap("Frage jetzt zeigen")
        waitForQuestion()
        key(KeyEvent.KEYCODE_NAVIGATE_IN) // "Ja", too early
        assertTrue(find("2 Schlucke") != null)
        SystemClock.sleep(1100)
        key(KeyEvent.KEYCODE_NAVIGATE_NEXT)
        waitFor { find("3 Schlucke") != null }
        shot("question")
        key(KeyEvent.KEYCODE_NAVIGATE_PREVIOUS)
        key(KeyEvent.KEYCODE_NAVIGATE_PREVIOUS)
        key(KeyEvent.KEYCODE_NAVIGATE_PREVIOUS)
        waitFor { find("1 Schluck") != null }
        key(KeyEvent.KEYCODE_NAVIGATE_IN)
        waitFor { "Trinkfrage: Ja, 1 Schluck (Taste unten rechts)" in log() }
        assertTrue("in der ersten Sekunde, ohne Wirkung" in log())
        waitFor { "lief keine Fahrt" in log() }
    }

    /** Were the question gone on the press, the release would reach the ride page: pause or lap on a Karoo. */
    @Test fun theQuestionStaysUntilTheAnswerKeyIsReleased() {
        open()
        tap("Frage jetzt zeigen")
        waitForQuestion()
        SystemClock.sleep(1100)
        instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_NAVIGATE_IN))
        SystemClock.sleep(400)
        onMain { assertTrue(resumed() is QuestionActivity, "closed before the key was released") }
        instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_NAVIGATE_IN))
        waitFor { "Trinkfrage: Ja, 2 Schlucke (Taste unten rechts)" in log() }
        waitFor { find("Einrichtung") != null }
    }

    @Test fun backKeyMeansNoAndDoesNotLeaveThePage() {
        open()
        tap("Frage jetzt zeigen")
        waitForQuestion()
        key(KeyEvent.KEYCODE_BACK)
        assertTrue(find("2 Schlucke") != null)
        SystemClock.sleep(1100)
        key(KeyEvent.KEYCODE_BACK)
        waitFor { "Trinkfrage: Nein (Taste unten links)" in log() }
    }

    @Test fun withoutAnswerTheQuestionClosesAndAPauseDuringItIsReported() {
        onMain { app.rideState(RideStatus.RECORDING); app.ask(Source.BUTTON) }
        waitFor { find("2 Schlucke") != null }
        onMain { app.rideState(RideStatus.PAUSED) }
        waitFor(15_000) { "keine Antwort, bleibt offen" in log() }
        waitFor { "ACHTUNG" in log() }
    }

    @Test fun anAutoPauseDuringTheQuestionIsNotBlamedOnTheKeys() {
        onMain { app.rideState(RideStatus.RECORDING); app.ask(Source.BUTTON) }
        waitForQuestion()
        onMain { app.rideState(RideStatus.PAUSED_AUTO) }
        SystemClock.sleep(1100)
        key(KeyEvent.KEYCODE_NAVIGATE_IN)
        waitFor { "Während der Frage: keine Pause, keine Runde" in log() }
        assertTrue("Auto-Pause" in log())
    }

    @Test fun byItselfOnlyWhenWantedAndNotWhileStanding() {
        shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        try {
            fun minute(m: Int) = onMain { app.onStream(DataType.Type.ELAPSED_TIME, mapOf(DataType.Field.ELAPSED_TIME to m * 60_000.0)) }
            onMain { app.fuel.loadSample(); app.rideState(RideStatus.RECORDING); app.speedMps = 7.0 }
            minute(15)
            assertTrue("offen (" !in log(), "switched off")
            onMain { app.prefs.askByItself = true; app.speedMps = 0.0 }
            minute(30)
            assertTrue("zurückgehalten: du stehst" in log(), log())
            onMain { app.speedMps = 7.0 }
            minute(31)
            waitFor { "Frage zum Essen offen (von selbst in der Fahrt)" in log() }
            waitFor { find("Orangen-Gel") != null }
        } finally {
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW default")
        }
    }

    @Test fun theMapButtonAndTheTextArrive() {
        context.startActivity(Intent(POI_ACTION).setPackage(context.packageName)
            .putExtra("poiId", "carbstock-1").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor { "Knopf am Kartenpunkt: angekommen (carbstock-1)" in log() }
        onMain { app.fuel.loadSample(); app.rideState(RideStatus.RECORDING); app.rideState(RideStatus.PAUSED) }
        assertTrue("Text in der Zwischenablage" in log())
        open()
        scrollTo("4 · Punkte")
        tap("3 Punkte zeigen")
        waitFor { find("Noch kein Standort") != null }
    }

    @Test fun thePhoneReachesTheKarooWhileThePageIsOpen() {
        open()
        waitFor { find("7 · Hotspot") != null }
        assertEquals("CarbStock Karoo erreicht.\n", URL("http://127.0.0.1:$PROBE_PORT/").readText())
        waitFor { "Netz: Aufruf von 127.0.0.1" in log() }
    }

    @Test fun aNewerVersionIsAnnounced() {
        val manifest = """{"packageName":"de.linolaske.carbstock.karoo","latestVersionCode":99,"latestVersion":"9.9","releaseNotes":"Probe"}"""
        val server = ServerSocket(0)
        thread {
            server.use { s ->
                s.accept().use { c ->
                    c.getInputStream().read(ByteArray(4096))
                    c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${manifest.length}\r\nConnection: close\r\n\r\n$manifest".toByteArray())
                }
            }
        }
        // the debug build speaks plain HTTP to its own machine only in this test
        onMain { app.updates.source = "http://127.0.0.1:${server.localPort}/manifest.json"; app.updates.check(force = true) }
        open()
        waitFor { find("Version 9.9 ist da") != null }
        shot("update")
        onMain { app.updates.source = "" }
    }

    @Test fun dataIsOnlyRequestedDuringARideOrWhileThePageIsOpen() {
        SystemClock.sleep(500)
        assertEquals(0, app.listening, "without ride and page")
        onMain { app.rideState(RideStatus.RECORDING) }
        assertEquals(0, app.listening, "a ride without a plan needs nothing")
        onMain { app.rideState(RideStatus.IDLE); app.fuel.loadSample(); app.rideState(RideStatus.RECORDING) }
        assertTrue(app.listening > 0)
        onMain { app.rideState(RideStatus.IDLE) }
        assertEquals(0, app.listening, "after the ride")
        open()
        assertTrue(app.listening > 0)
        onMain { resumed()!!.finish() }
        waitFor { app.listening == 0 }
    }

    @Test fun rideTimeAndGradeAreReportedWithoutARouteAndThroughAPause() {
        onMain {
            app.rideState(RideStatus.RECORDING)
            app.onStream(DataType.Type.ELAPSED_TIME, mapOf(DataType.Field.ELAPSED_TIME to 125_000.0))
            app.onStream(DataType.Type.ELEVATION_GRADE, mapOf(DataType.Field.ELEVATION_GRADE to 1.5))
        }
        assertTrue("Ohne geladene Route: Fahrzeit kommt an" in log())
        assertTrue("Ohne geladene Route: Steigung kommt an" in log())
        onMain { app.rideState(RideStatus.PAUSED) }
        SystemClock.sleep(8_500)
        onMain { app.rideState(RideStatus.RECORDING) }
        assertTrue("Fahrzeit stand in der Pause still" in log(), log())
        onMain { app.rideState(RideStatus.IDLE) }
        assertTrue("Datenströme in" in log())
        assertTrue("Fahrzeit 1" in log())
    }

    @Test fun pointsAreRemovedWhileTheMapIsWatched() {
        val sent = mutableListOf<MapEffect>()
        onMain {
            app.location = 50.0 to 8.0
            app.map = null
            app.showPoints()
            assertTrue("Öffne die Karte" in app.hidePoints())
            app.map = recorder(sent)
        }
        assertTrue(sent.single() is ShowSymbols, "first they have to be seen")
        // the app writes its log line right after handing the effect over
        waitFor(15_000) { sent.lastOrNull() is HideSymbols && "Entfernen gesendet" in log() }
        onMain { app.map = null }
    }

    @Test fun theLogSpeaksGermanAndAClearedLogComesBack() {
        onMain { app.fuel.loadSample(); app.rideState(RideStatus.RECORDING); app.rideState(RideStatus.PAUSED) }
        assertTrue("Zwischenablage (Fahrt: pausiert)" in log(), log())
        open()
        scrollTo("Protokoll")
        tap("Protokoll anzeigen")
        tap("Protokoll leeren")
        assertTrue("Fahrt: pausiert" !in log())
        tap("Leeren rückgängig machen")
        waitFor { "Fahrt: pausiert" in log() }
        onMain {
            var at = find0("Protokoll") as View
            while (at !is android.widget.ScrollView) at = at.parent as View
            at.fullScroll(View.FOCUS_DOWN)
        }
        SystemClock.sleep(600)
        shot("page-log")
    }

    @Test fun aLateHintIsWrittenDown() {
        onMain { app.alertLater(1_000) }
        waitFor { "nach 1 s statt 1 s" in log() }
    }

    @Test fun duringARideNothingSearchesForANewVersion() {
        ServerSocket(0).use { server ->
            server.soTimeout = 1500
            onMain { app.updates.source = "http://127.0.0.1:${server.localPort}/manifest.json"; app.rideState(RideStatus.RECORDING) }
            try {
                open()
                scrollTo("8 · Updates")
                waitFor { find("Während der Fahrt wird nicht gesucht.") != null }
                var enabled = true
                val button = find("Jetzt suchen")!!
                onMain { enabled = button.isEnabled }
                assertFalse(enabled, "the button is greyed out during a ride")
                shot("update-in-ride")
                onMain { app.updates.check(force = true) }
                assertTrue(runCatching { server.accept() }.isFailure, "a request went out during a ride")
            } finally {
                onMain { app.updates.source = "" }
            }
        }
    }

    @Test fun duringARideThePhoneCannotReachTheKaroo() {
        onMain { app.rideState(RideStatus.RECORDING) }
        open()
        SystemClock.sleep(500)
        assertTrue(runCatching { URL("http://127.0.0.1:$PROBE_PORT/").readText() }.isFailure)
    }

    // --- helpers

    private fun <T : Any> recorder(into: MutableList<T>) = object : Emitter<T> {
        private var cancelled: () -> Unit = {}
        override fun onNext(t: T) { into.add(t) }
        override fun onError(t: Throwable) {}
        override fun onComplete() {}
        override fun setCancellable(cancellable: () -> Unit) { cancelled = cancellable }
        override fun cancel() = cancelled()
    }

    private fun log() = app.prefs.log

    private fun shell(command: String) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
    }

    private fun open() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        waitFor { find("Einrichtung") != null }
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun resumed(): Activity? = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()

    private fun findIn(view: View, text: String): TextView? {
        if (view.visibility != View.VISIBLE) return null
        if (view is TextView && (view.text.startsWith(text) && (text != "1 Schluck" || view.text.toString() == text))) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findIn(view.getChildAt(i), text)?.let { return it }
        return null
    }

    private fun find0(text: String) = findIn(resumed()!!.window.decorView, text)!!

    private fun find(text: String): TextView? {
        var found: TextView? = null
        onMain { resumed()?.let { found = findIn(it.window.decorView, text) } }
        return found
    }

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

    /** Keys only reach the question once its window has the focus, which takes a moment on a slow machine. */
    private fun waitForQuestion() = waitFor {
        var focused = false
        onMain { focused = resumed().let { it is QuestionActivity && it.hasWindowFocus() } }
        focused
    }

    private fun key(code: Int) {
        instrumentation.sendKeyDownUpSync(code)
        SystemClock.sleep(150)
    }

    private fun waitFor(ms: Long = 8_000, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + ms
        while (!condition()) {
            if (SystemClock.elapsedRealtime() > until) { shot("failed"); fail("Not reached. Log:\n${log()}") }
            SystemClock.sleep(100)
        }
    }

    private fun shot(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(400)
        val picture = instrumentation.uiAutomation.takeScreenshot() ?: return
        val dir = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        File(dir, "$name-$theme.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
