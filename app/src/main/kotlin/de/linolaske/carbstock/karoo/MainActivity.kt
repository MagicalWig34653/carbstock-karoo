package de.linolaske.carbstock.karoo

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
private const val LOG_SHOWN = 40

/** One page: a card per probe with what to do, what should happen and what has happened. */
class MainActivity : Activity() {
    private val app get() = application as App
    private lateinit var page: LinearLayout
    /** Parts of the page that follow the state without rebuilding it. */
    private val followers = mutableListOf<() -> Unit>()
    private val hotspot = HotspotProbe { from -> app.log("Netz: Aufruf von $from beantwortet") }
    private val say = HashMap<String, String>()

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            app.handler.postDelayed(this, 1000)
        }
    }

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
        app.updates.check()
        hotspot.start()
        ticker.run()
    }

    override fun onPause() {
        super.onPause()
        app.onChange = null
        app.updates.onChange = null
        app.handler.removeCallbacks(ticker)
        hotspot.stop()
    }

    private fun refresh() = followers.forEach { it() }

    private fun build() {
        page.addView(text("CarbStock · Testversion", 22f, bold = true))
        live(page) { "Version ${BuildConfig.VERSION_NAME} · Karoo-Software ${Build.VERSION.INCREMENTAL}" }
        val news = card("Neue Version")
        live(news) { app.updates.available?.let { "Version ${it.version} ist da. Der Karoo bietet sie bei den Erweiterungen an.\n${it.notes ?: ""}" } ?: "" }
        followers += { news.visibility = if (app.updates.available != null) View.VISIBLE else View.GONE }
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
            toggle("In der Fahrt jede Minute von selbst fragen", app.prefs.askByItself) { app.prefs.askByItself = it }
            toggle("Dabei nicht im Stand und kurz vor dem Abbiegen", app.prefs.holdBack) { app.prefs.holdBack = it }
            val allow = button("Über anderen Apps erlauben") {
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
                    .onFailure { app.log("Der Karoo hat keine Seite für „Über anderen Apps“"); say["ask"] = "Diese Einstellung gibt es hier nicht." }
            }
            val allowHint = text("Nur nötig, wenn die Frage nicht von selbst aufgeht.", 14f, muted = true).also(::addView)
            followers += {
                val v = if (Settings.canDrawOverlays(this@MainActivity)) View.GONE else View.VISIBLE
                allow.visibility = v
                allowHint.visibility = v
            }
        }

        card("2 · Feld antippen").apply {
            help("Auf einer Fahrtseite das Feld „CarbStock Test“ hinzufügen und antippen: Die Frage geht auf. Danach lange drücken: Kommt noch das Menü des Karoo?")
        }

        card("3 · Hinweis auf anderen Seiten").apply {
            help("Während einer Testfahrt: Knopf drücken, zur Karte wechseln. Nach 20 Sekunden soll oben ein Hinweis erscheinen.")
            button("Hinweis in 20 Sekunden") {
                say["alert"] = "Vorgemerkt. Wechsle zur Karte."
                app.handler.postDelayed({
                    app.log(if (app.alert("CarbStock Test", "Siehst du das auf der Karte?")) "Hinweis gesendet" else "Hinweis: keine Verbindung zum Karoo")
                }, DELAY_MS)
            }
            live(this) { say["alert"] ?: "" }
        }

        card("4 · Punkte auf der Karte").apply {
            help("Setzt drei Punkte 150 m um dich. Den Punkt „Riegel“ antippen: Gibt es den Knopf „Gegessen“? Danach entfernen: Sind sie weg?")
            button("3 Punkte zeigen") { say["map"] = app.showPoints() }
            button("Punkte entfernen") { say["map"] = app.hidePoints() }
            live(this) { say["map"] ?: "" }
        }

        card("5 · Text für die Beschreibung").apply {
            help("Testfahrt beenden und auf der Seite danach in die Beschreibung einfügen. Der Text liegt dann schon bereit.")
            button("Text jetzt kopieren") { app.copyText(); say["text"] = "Kopiert." }
            live(this) { say["text"] ?: "" }
        }

        card("6 · Werte vom Karoo").apply {
            help("Kalorien ohne Leistungsmesser? Ändert sich „auf der Route“, wenn du sie verlässt?")
            live(this) {
                fun n(v: Double?, unit: String) = v?.let { "${Math.round(it)} $unit" } ?: "kein Wert"
                "Kalorien: ${n(app.calories, "kcal")}\nLeistung: ${n(app.power, "W")}\n" +
                    "Tempo: ${n(app.speedMps?.times(3.6), "km/h")}\nNavigation: ${app.route}\n" +
                    "Auf der Route: ${app.onRoute?.let { if (it == 0.0) "nein (0)" else "ja (${Math.round(it)})" } ?: "kein Wert"}\n" +
                    "Bis zum Abbiegen: ${n(app.turnM, "m")}"
            }
        }

        card("7 · Hotspot des iPhones").apply {
            help("Karoo mit dem Hotspot verbinden, diese Seite offen lassen und am iPhone in Safari die Adresse öffnen.")
            live(this) {
                hotspot.addresses().joinToString("\n") { "http://$it:$PROBE_PORT" }.ifEmpty { "Kein Netz. Erst mit WLAN oder Hotspot verbinden." }
            }
        }

        card("8 · Updates").apply {
            help("Die App sucht alle 6 Stunden nach einer neuen Version. Nach dem Update müssen die Schalter und das Protokoll noch da sein.")
            toggle("Nach neuen Versionen suchen", app.prefs.searchUpdates) { app.prefs.searchUpdates = it }
            button("Jetzt suchen") { app.updates.check(force = true) }
            live(this) {
                app.updates.status() ?: app.updates.available?.let { "Version ${it.version} ist da." }
                    ?: if (BuildConfig.MANIFEST_URL.isEmpty()) "Diese Testfassung sucht nicht." else "Suche ist aus."
            }
        }

        card("Protokoll").apply {
            live(this) { app.prefs.log.lineSequence().take(LOG_SHOWN).joinToString("\n").ifEmpty { "Noch nichts passiert." } }
            button("Protokoll leeren") { app.prefs.log = "" }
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

    private fun LinearLayout.button(label: String, tap: () -> Unit): TextView {
        val view = text(label, 17f, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setTextColor(getColor(R.color.on_accent))
            background = GradientDrawable().apply { setColor(getColor(R.color.accent)); cornerRadius = dp(8).toFloat() }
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
