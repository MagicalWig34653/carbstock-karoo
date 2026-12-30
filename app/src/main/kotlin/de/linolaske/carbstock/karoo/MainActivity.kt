package de.linolaske.carbstock.karoo

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import io.hammerhead.karooext.models.Symbol

private const val DELAY_MS = 20_000L
private const val DARK_MS = 120_000L
private const val LOG_SHOWN = 40
/** The door for the iPhone closes by itself. */
private const val HOTSPOT_MS = 5 * 60_000L

/** One page: a card per probe with what to do, what should happen and what has happened. */
class MainActivity : Activity() {
    private val app get() = application as App
    private lateinit var page: LinearLayout
    /** Parts of the page that follow the state without rebuilding it. */
    private val followers = mutableListOf<() -> Unit>()
    private val hotspot = HotspotProbe { from ->
        app.log("Netz: Aufruf von $from beantwortet")
        if (from != "127.0.0.1") app.prove(Probe.HOTSPOT)
    }
    private val say = HashMap<String, String>()

    private var logOpen = false

    private val closeDoor = Runnable { hotspot.stop(); refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = column().apply { setPadding(dp(8), dp(8), dp(8), dp(24)) }
        setContentView(ScrollView(this).apply { addView(page) })
        build()
        fromMap(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        fromMap(intent)
    }

    private fun fromMap(intent: Intent) {
        if (intent.action == POI_ACTION) app.log("Knopf am Kartenpunkt: angekommen (${intent.getStringExtra(Symbol.POI.EXTRA_POI_ID) ?: "ohne Punkt-ID"})")
    }

    override fun onResume() {
        super.onResume()
        app.onChange = ::refresh
        app.updates.onChange = { runOnUiThread(::refresh) }
        // no search and no open door during a ride
        if (app.ride == RideStatus.IDLE) {
            app.updates.check()
            hotspot.start()
            app.handler.postDelayed(closeDoor, HOTSPOT_MS)
        }
        app.pageOpen = true
        refresh()
    }

    override fun onPause() {
        super.onPause()
        app.onChange = null
        app.updates.onChange = null
        app.pageOpen = false
        app.handler.removeCallbacks(closeDoor)
        hotspot.stop()
    }

    /** The page is drawn again only when something changed. */
    private fun refresh() {
        if (app.ride != RideStatus.IDLE) hotspot.stop()
        followers.forEach { it() }
    }

    private fun build() {
        page.addView(text("CarbStock", 22f, bold = true))
        live(page) { "Version ${BuildConfig.VERSION_NAME} · Karoo-Software ${Build.VERSION.INCREMENTAL}" }
        val news = card("Neue Version")
        live(news) { app.updates.available?.let { "Version ${it.version} ist da. Der Karoo bietet sie bei den Erweiterungen an.\n${it.notes ?: ""}" } ?: "" }
        followers += { news.visibility = if (app.updates.available != null) View.VISIBLE else View.GONE }
        card("Einrichtung").apply {
            help("Damit CarbStock während der Fahrt von selbst fragen darf.")
            val state = text("", 16f, bold = true).also(::addView)
            val allow = button("Über anderen Apps erlauben") {
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
                    .onFailure { app.log("Der Karoo hat keine Seite für „Über anderen Apps“"); say["setup"] = "Diese Einstellung gibt es hier nicht." }
            }
            val without = text("Ohne sie kommt ein Hinweis, und du tippst auf ein CarbStock-Feld.", 14f, muted = true).also(::addView)
            live(this) { say["setup"] ?: "" }
            followers += {
                val granted = Settings.canDrawOverlays(this@MainActivity)
                state.text = if (granted) "✓ Über anderen Apps: erlaubt" else "Über anderen Apps: noch nicht erlaubt"
                allow.visibility = if (granted) View.GONE else View.VISIBLE
                without.visibility = allow.visibility
            }
            toggle("In der Fahrt von selbst fragen", app.prefs.askByItself) { app.askByItself(it) }
            toggle("Dabei nicht im Stand und kurz vor dem Abbiegen", app.prefs.holdBack) { app.prefs.holdBack = it; app.listen() }
        }

        card("Plan").apply {
            live(this) {
                app.fuel.plan?.let {
                    "${it.title} · ${it.durationMinutes / 60}:${(it.durationMinutes % 60).toString().padStart(2, '0')} h · " +
                        "${Math.round(it.carbsPerHourG)} g Carbs je Stunde · ${it.items.size} Posten"
                } ?: if (app.fuel.unknownVersion) "Der Plan ist neuer als diese App. Bitte CarbStock aktualisieren."
                else "Noch kein Plan. Zum Ausprobieren den Beispielplan laden."
            }
            help("Die Datenfelder „Als Nächstes“, „Nur Essen“, „Nur Trinken“, „Carbs“, „Natrium“ und „Plan“ legst du am Karoo auf deine Fahrtseiten. Ein neuer Plan gilt ab der nächsten Fahrt.")
            val open = button("Bestätigen und tauschen") { startActivity(Intent(this@MainActivity, RideActivity::class.java)) }
            val load = button("Beispielplan laden") { app.fuel.loadSample() }
            val remove = button("Plan entfernen", quiet = true) { app.fuel.removePlan() }
            followers += {
                val loaded = app.fuel.plan != null || app.fuel.unknownVersion
                open.visibility = if (app.fuel.plan != null && app.ride != RideStatus.IDLE) View.VISIBLE else View.GONE
                load.visibility = if (loaded) View.GONE else View.VISIBLE
                remove.visibility = if (loaded) View.VISIBLE else View.GONE
            }
        }

        card("Proben am Karoo").apply {
            help("Was auf dem Gerät schon belegt ist und was noch offen ist.")
            live(this) {
                Probe.entries.sortedBy { app.proven(it) }.joinToString("\n") { (if (app.proven(it)) "belegt · " else "offen · ") + it.label }
            }
        }

        page.addView(text("Keine echte Fahrt nötig. Zum Prüfen von Pause und Runde eine Testfahrt im Stand starten und danach verwerfen.", 14f, muted = true))

        card("1 · Trinkfrage und Tasten").apply {
            help("Die Frage liegt 10 Sekunden im unteren Drittel. Tasten: oben links −, oben rechts +, unten links Nein, unten rechts Ja.")
            button("Frage jetzt zeigen") { app.ask(Source.BUTTON) }
            button("Frage in 20 Sekunden zeigen") {
                app.log("Trinkfrage in 20 s vorgemerkt")
                app.handler.postDelayed({ app.ask(Source.DELAYED) }, DELAY_MS)
                say["ask"] = "Wechsle jetzt zur Fahrtseite und warte."
            }
            live(this) { say["ask"] ?: "" }
        }

        card("2 · Feld antippen").apply {
            help("Auf einer Fahrtseite ein CarbStock-Feld antippen: Die Seite zum Bestätigen geht auf. Danach lange drücken: Kommt noch das Menü des Karoo?")
        }

        card("3 · Hinweis auf anderen Seiten").apply {
            help("Während einer Testfahrt: Knopf drücken, zur Karte wechseln. Nach 20 Sekunden soll oben ein Hinweis erscheinen.")
            button("Hinweis in 20 Sekunden") {
                say["alert"] = "Vorgemerkt. Wechsle zur Karte."
                app.alertLater(DELAY_MS)
            }
            help("Danach dasselbe mit dunklem Bildschirm: Knopf drücken und warten. Kommt der Hinweis nach 2 Minuten?")
            button("Hinweis in 2 Minuten (Bildschirm dunkel)") {
                say["alert"] = "Vorgemerkt. Lass den Bildschirm dunkel werden."
                app.alertLater(DARK_MS)
            }
            live(this) { say["alert"] ?: "" }
        }

        card("4 · Punkte auf der Karte").apply {
            help("Setzt drei Punkte 150 m um dich. Den Punkt „Riegel“ antippen: Gibt es den Knopf „Gegessen“? Danach „Punkte entfernen“ und auf der Karte zusehen.")
            button("3 Punkte zeigen") { say["map"] = app.showPoints() }
            button("Punkte entfernen") { say["map"] = app.hidePoints() }
            live(this) { say["map"] ?: "" }
        }

        card("5 · Text für die Beschreibung").apply {
            help("Testfahrt beenden und auf der Seite danach in die Beschreibung einfügen. Der Text liegt dann schon bereit.")
            button("Text jetzt kopieren") {
                say["text"] = if (app.fuel.pasteText() == null) "Noch keine Fahrt mit Plan." else "Kopiert."
                app.copyText()
            }
            live(this) { say["text"] ?: "" }
        }

        card("6 · Werte vom Karoo").apply {
            help("Einmal ohne Route fahren: Kommen Fahrzeit und Steigung? Dann mindestens 10 Sekunden pausieren. Mit Route: Ändert sich „Auf der Route“, wenn du sie verlässt? Und kommen Kalorien ohne Leistungsmesser?")
            live(this) {
                fun n(v: Double?, unit: String) = v?.let { "${Math.round(it)} $unit" } ?: "kein Wert"
                "Fahrzeit ohne Pausen (Rohwert): ${app.rideTime?.let { Math.round(it).toString() } ?: "kein Wert"}\n" +
                    "Steigung: ${app.grade?.let { "${Math.round(it)} %" } ?: "kein Wert"}\n" +
                    "Kalorien: ${n(app.calories, "kcal")}\nLeistung: ${n(app.power, "W")}\n" +
                    "Tempo: ${n(app.speedMps?.times(3.6), "km/h")}\nNavigation: ${app.route}\n" +
                    "Auf der Route: ${app.onRoute?.let { if (it == 0.0) "nein (0)" else "ja (${Math.round(it)})" } ?: "kein Wert"}\n" +
                    "Bis zum Abbiegen: ${n(app.turnM, "m")}"
            }
        }

        card("7 · Hotspot des iPhones").apply {
            help("Karoo mit dem Hotspot verbinden, diese Seite offen lassen und am iPhone in Safari die Adresse öffnen. Die Adresse geht 5 Minuten lang und nie während einer Fahrt.")
            live(this) {
                if (!hotspot.running) {
                    if (app.ride != RideStatus.IDLE) "Während einer Fahrt ist der Zugang aus." else "Zugang geschlossen. Öffne die App neu."
                } else hotspot.addresses().joinToString("\n") { "http://$it:$PROBE_PORT" }.ifEmpty { "Kein Netz. Erst mit WLAN oder Hotspot verbinden." }
            }
        }

        card("8 · Updates").apply {
            help("Beim Öffnen sucht die App nach einer neuen Version, höchstens alle 6 Stunden und nie während einer Fahrt. Nach dem Update müssen die Schalter und das Protokoll noch da sein.")
            toggle("Nach neuen Versionen suchen", app.prefs.searchUpdates) { app.prefs.searchUpdates = it }
            val search = button("Jetzt suchen") { app.updates.check(force = true) }
            followers += {
                search.isEnabled = !app.updates.riding
                search.alpha = if (app.updates.riding) 0.4f else 1f
            }
            live(this) {
                app.updates.status() ?: app.updates.available?.let { "Version ${it.version} ist da." }
                    ?: if (BuildConfig.MANIFEST_URL.isEmpty()) "Diese Testfassung sucht nicht." else "Suche ist aus."
            }
        }

        card("Protokoll").apply {
            val show = button("Protokoll anzeigen", quiet = true) { logOpen = !logOpen }
            live(this) { if (!logOpen) "" else app.prefs.log.lineSequence().take(LOG_SHOWN).joinToString("\n").ifEmpty { "Noch nichts passiert." } }
            val clear = button("Protokoll leeren", quiet = true) { app.clearLog() }
            val undo = button("Leeren rückgängig machen", quiet = true) { app.restoreLog() }
            followers += {
                show.text = if (logOpen) "Protokoll ausblenden" else "Protokoll anzeigen"
                clear.visibility = if (!logOpen || app.prefs.log.isEmpty()) View.GONE else View.VISIBLE
                undo.visibility = if (!logOpen || app.prefs.cleared.isEmpty()) View.GONE else View.VISIBLE
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun card(title: String): LinearLayout = column().apply {
        background = GradientDrawable().apply { setColor(getColor(R.color.card)); cornerRadius = dp(10).toFloat() }
        setPadding(dp(10), dp(8), dp(10), dp(10))
        addView(text(title, 18f, bold = true))
        page.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    private fun text(value: String, size: Float, bold: Boolean = false, muted: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(getColor(if (muted) R.color.muted else R.color.ink))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun LinearLayout.help(value: String) = addView(text(value, 15f, muted = true))

    /** A text that follows the state; hidden while it has nothing to say. */
    private fun live(into: LinearLayout, value: () -> String) {
        val view = text("", 16f)
        into.addView(view)
        followers += {
            val now = value()
            if (view.text.toString() != now) view.text = now
            view.visibility = if (now.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun LinearLayout.button(label: String, quiet: Boolean = false, tap: () -> Unit): TextView {
        val view = text(label, 17f, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setTextColor(getColor(if (quiet) R.color.ink else R.color.on_accent))
            val face = GradientDrawable().apply { setColor(getColor(if (quiet) R.color.key else R.color.accent)); cornerRadius = dp(8).toFloat() }
            background = RippleDrawable(ColorStateList.valueOf(getColor(R.color.pressed)), face, null)
            isClickable = true
            isFocusable = true
            setOnClickListener { tap(); refresh() }
        }
        addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        return view
    }

    private fun LinearLayout.toggle(label: String, on: Boolean, set: (Boolean) -> Unit) {
        addView(Switch(context).apply {
            text = label
            textSize = 16f
            setTextColor(getColor(R.color.ink))
            minHeight = dp(48)
            isChecked = on
            setOnCheckedChangeListener { _, v -> set(v); refresh() }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
    }
}
