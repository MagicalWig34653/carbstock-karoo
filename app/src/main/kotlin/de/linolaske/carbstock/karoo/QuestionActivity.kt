package de.linolaske.carbstock.karoo

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import carbstock.core.ANSWER_WITHIN_MS
import carbstock.core.Answer
import carbstock.core.DrinkQuestion
import carbstock.core.KEY_GUARD_MS
import carbstock.core.Key
import carbstock.core.PlanItem
import carbstock.core.PlanItemKind
import carbstock.core.PlanProduct
import carbstock.core.sips

/** After the question closed, the Karoo gets this long to report a pause or lap its keys may have caused. */
private const val SETTLE_MS = 2_000L
/** An answer key that never reports its release must not keep the question open. */
private const val RELEASE_WITHIN_MS = 1_500L

/**
 * The drink question over the lower third of the ride page, for ten seconds. The four hardware keys answer it, each by
 * its corner; while it is in front it takes them, so that they neither pause the ride nor mark a lap (that is the probe).
 */
class QuestionActivity : Activity() {
    private val app get() = application as App
    private lateinit var question: DrinkQuestion
    private var openedAt = 0L
    /** The plan item asked about; null for the probe of the keys. */
    private var itemId: String? = null
    private var item: PlanItem? = null
    /** For food: what is planned first, then the reserve; minus and plus switch. */
    private var choices = emptyList<PlanProduct>()
    private var source = Source.BUTTON
    private var disturbancesBefore = 0
    private var how = ""
    private var done = false
    /** The key that answered and is still held down. */
    private var held: Key? = null
    private val releaseOverdue = Runnable { close() }

    private lateinit var title: TextView
    private lateinit var note: TextView
    private lateinit var keys: List<TextView>

    private val ticker = object : Runnable {
        override fun run() {
            if (question.expire(SystemClock.elapsedRealtime())) { close(); return }
            draw()
            // drawn once a second, when the countdown changes
            app.handler.postDelayed(this, 1000 - (SystemClock.elapsedRealtime() - openedAt) % 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        source = intent.getStringExtra("source")?.let(Source::valueOf) ?: Source.BUTTON
        itemId = intent.getStringExtra("item")
        setFinishOnTouchOutside(false)
        window.setGravity(Gravity.BOTTOM)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        setContentView(layout())
        window.setLayout(MATCH_PARENT, resources.displayMetrics.heightPixels / 3)
        start()
    }

    private fun start() {
        openedAt = SystemClock.elapsedRealtime()
        val ride = app.fuel.ride
        item = ride?.open()?.firstOrNull { it.item.id == itemId }?.item
        val food = item?.takeIf { it.kind == PlanItemKind.EAT }
        choices = food?.product?.let { listOf(it) + ride!!.reserve() } ?: emptyList()
        question = DrinkQuestion(openedAt, if (food != null) 1 else item?.sips ?: 2)
        disturbancesBefore = app.disturbances
        how = ""
        done = false
        held = null
        app.handler.removeCallbacks(releaseOverdue)
        app.questionShownAt = openedAt
        app.questionOpen = true
        app.log("$asking offen (${describe(source)})")
        labelSteps()
        if (source == Source.AUTOMATIC) app.prove(Probe.ASKS_BY_ITSELF)
        if (source == Source.FIELD) app.prove(Probe.FIELD_TAP)
        app.handler.removeCallbacks(ticker)
        ticker.run()
    }

    private val asking get() = if (choices.isEmpty()) "Trinkfrage" else "Frage zum Essen"

    /** Minus and plus: sips of a drink, or another product for food; with words, for the eye and for reading out. */
    private fun labelSteps() {
        val (minus, plus) = keys
        val food = choices.isNotEmpty()
        fun step(key: TextView, sign: String, spokenFood: String, spokenDrink: String) {
            key.text = if (!food) sign else android.text.SpannableString("$sign\nProdukt").apply {
                setSpan(android.text.style.RelativeSizeSpan(0.6f), sign.length + 1, length, 0)
            }
            key.contentDescription = if (food) spokenFood else spokenDrink
            key.visibility = if (food && choices.size < 2) android.view.View.INVISIBLE else android.view.View.VISIBLE
        }
        step(minus, if (food) "‹" else "−", "Vorheriges Produkt", "Ein Schluck weniger")
        step(plus, if (food) "›" else "+", "Nächstes Produkt aus der Reserve", "Ein Schluck mehr")
    }

    private fun describe(s: Source) = when (s) {
        Source.BUTTON -> "Knopf in der App"
        Source.DELAYED -> "von selbst nach 20 s"
        Source.AUTOMATIC -> "von selbst in der Fahrt"
        Source.FIELD -> "Feld angetippt"
    }

    private fun press(key: Key, by: String) {
        if (!question.press(key, SystemClock.elapsedRealtime())) return
        how = by
        if (app.ride != RideStatus.IDLE && by != "Tippen" && question.answer != null) app.prove(Probe.KEY_ANSWER)
        draw()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = Key.of(event.keyCode)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            // an unknown key is a finding of its own, so it keeps the name Android gives it
            val name = key?.corner ?: KeyEvent.keyCodeToString(event.keyCode).removePrefix("KEYCODE_")
            val early = SystemClock.elapsedRealtime() - openedAt < KEY_GUARD_MS
            app.log("Taste $name" + if (early) " in der ersten Sekunde, ohne Wirkung" else if (key == null) ", unbekannt" else "")
            if (key != null) press(key, "Taste $name")
            // stay until the release: it would otherwise reach the ride page, where this key pauses or marks a lap
            if (key != null && held == null && question.answer != null && !done) {
                held = key
                app.handler.postDelayed(releaseOverdue, RELEASE_WITHIN_MS)
            }
        }
        if (event.action == KeyEvent.ACTION_UP && key != null && key == held) close()
        // our four keys are swallowed, down and up, even when they have no effect yet
        return if (key != null) true else super.dispatchKeyEvent(event)
    }

    private val Key.corner get() = when (this) {
        Key.MINUS -> "oben links"
        Key.PLUS -> "oben rechts"
        Key.NO -> "unten links"
        Key.YES -> "unten rechts"
    }

    private fun close() {
        if (done) return
        done = true
        app.handler.removeCallbacks(ticker)
        app.handler.removeCallbacks(releaseOverdue)
        app.questionOpen = false
        val answer = when (question.answer) {
            Answer.YES -> "Ja, ${chosen?.name ?: sips(question.sips)}"
            Answer.NO -> "Nein"
            else -> "keine Antwort, bleibt offen"
        }
        app.log("$asking: $answer" + if (how.isEmpty()) "" else " ($how)")
        record()
        val app = app
        val before = disturbancesBefore
        val wasRecording = app.ride != RideStatus.IDLE
        app.handler.postDelayed({
            app.log(when {
                !wasRecording -> "Dabei lief keine Fahrt, Pause und Runde nicht geprüft"
                app.disturbances == before -> "Während der Frage: keine Pause, keine Runde".also { app.prove(Probe.NO_PAUSE_OR_LAP) }
                else -> "ACHTUNG: Während der Frage gab es eine Pause oder Runde"
            })
        }, SETTLE_MS)
        finish()
    }

    private val chosen get() = choices.getOrNull((question.sips - 1) % maxOf(1, choices.size))

    /** The answer goes into the log of the ride: yes is taken, no is left out, no answer stays open. */
    private fun record() {
        val id = item?.id ?: return
        val food = chosen
        app.fuel.act { ride ->
            if (ride.open().none { it.item.id == id }) return@act
            when (question.answer) {
                Answer.YES -> {
                    if (food != null && food.id != item?.product?.id) ride.swapWithReserve(id, food.id)
                    ride.confirm(id, if (food == null) question.sips else null)
                }
                Answer.NO -> ride.skip(id)
                else -> {}
            }
        }
    }

    /** Asked again while still open: start over. */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        source = intent.getStringExtra("source")?.let(Source::valueOf) ?: source
        itemId = intent.getStringExtra("item")
        start()
    }

    override fun onStop() {
        super.onStop()
        // covered or left: the item stays open
        close()
    }

    private fun draw() {
        val since = SystemClock.elapsedRealtime() - openedAt
        val food = chosen
        val name = food?.name ?: sips(question.sips)
        // one line per word at most, so a product name shrinks instead of breaking inside a word
        title.maxLines = name.split(' ').size.coerceAtMost(2)
        title.text = name
        note.text = (if (food != null) "Gegessen?" else "Getrunken?") + "\nnoch ${((ANSWER_WITHIN_MS - since + 999) / 1000).coerceAtLeast(0)} s"
        keys.forEach { it.alpha = if (since < KEY_GUARD_MS) 0.35f else 1f }
    }

    private fun layout(): LinearLayout {
        fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
        fun key(label: String, k: Key, filled: Boolean) = TextView(this).apply {
            text = label
            textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(getColor(if (filled) R.color.on_accent else R.color.ink))
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(getColor(R.color.pressed)),
                android.graphics.drawable.ColorDrawable(getColor(if (filled) R.color.accent else R.color.key)), null,
            )
            setOnClickListener { press(k, "Tippen"); if (question.answer != null) close() }
        }
        val minus = key("−", Key.MINUS, false)
        val plus = key("+", Key.PLUS, false)
        val no = key("Nein", Key.NO, false)
        val yes = key("Ja", Key.YES, true)
        keys = listOf(minus, plus, no, yes)
        title = TextView(this).apply { textSize = 22f; setTextColor(getColor(R.color.ink)); gravity = Gravity.CENTER; setTypeface(typeface, android.graphics.Typeface.BOLD) }
        title.setAutoSizeTextTypeUniformWithConfiguration(12, 22, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        note = TextView(this).apply { textSize = 14f; setTextColor(getColor(R.color.muted)); gravity = Gravity.CENTER }
        fun row(left: TextView, middle: TextView, right: TextView) = LinearLayout(this).apply {
            addView(left, LinearLayout.LayoutParams(dp(68), MATCH_PARENT))
            addView(middle, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            addView(right, LinearLayout.LayoutParams(dp(68), MATCH_PARENT))
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.card))
            addView(android.view.View(context).apply { setBackgroundColor(getColor(R.color.accent)) }, MATCH_PARENT, dp(3))
            addView(row(minus, title, plus), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(row(no, note, yes), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(4) })
        }
    }
}
