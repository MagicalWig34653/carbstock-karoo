package de.linolaske.carbstock.karoo

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import carbstock.core.Field
import carbstock.core.LogEntry
import carbstock.core.LogKind
import carbstock.core.Open
import carbstock.core.PlanItemKind
import carbstock.core.Ride
import carbstock.core.detailOf
import carbstock.core.sips
import carbstock.core.titleOf

/**
 * The page a tap on a data field opens: confirm, later, leave out, swap, the bottle level, extra food and undo. Built
 * again after every tap and every new minute.
 */
class RideActivity : Activity() {
    private val app get() = application as App
    private lateinit var page: LinearLayout
    private val chosenSips = HashMap<String, Int>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = column().apply { setPadding(dp(8), dp(8), dp(8), dp(24)) }
        setContentView(ScrollView(this).apply { addView(page) })
    }

    /** Tapped again on another field while the page was still there. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        app.onChange = ::build
        if (intent.getStringExtra("field") != null) app.prove(Probe.FIELD_TAP)
        build()
    }

    override fun onPause() {
        super.onPause()
        app.onChange = null
    }

    private fun act(change: (Ride) -> Unit) {
        app.fuel.act(change)
        build()
    }

    private fun build() {
        page.removeAllViews()
        val ride = app.fuel.ride
        val message = when {
            app.fuel.unknownVersion -> "Der Plan ist neuer als diese App. Bitte CarbStock aktualisieren."
            ride == null -> "Kein Plan. In CarbStock laden."
            app.ride == RideStatus.IDLE -> "Bestätigen geht, sobald eine Fahrt läuft."
            else -> null
        }
        if (ride == null || message != null) {
            page.addView(text("CarbStock", 20f, bold = true))
            page.addView(text(message!!, 16f))
            return
        }
        val open = ride.open()
        val food = open.firstOrNull { it.item.kind == PlanItemKind.EAT }
        val drink = open.firstOrNull { it.item.kind != PlanItemKind.EAT }
        // what was tapped stands first; otherwise what is due first
        val first = when (intent.getStringExtra("field")?.let(Field::valueOf)) {
            Field.EAT, Field.CARBS -> food
            Field.DRINK -> drink
            else -> null
        }
        val next = listOfNotNull(food, drink).sortedWith(compareBy({ it !== first }, { it.due }))
        if (next.isEmpty()) card("Plan fertig").addView(text("Alles erledigt.", 16f))
        for (entry in next) item(ride, entry)
        bottles(ride)
        val reserve = ride.reserve()
        if (reserve.isNotEmpty()) card("Zusätzlich gegessen").apply {
            for (product in reserve) button("Zusätzlich: ${product.name}", quiet = true) { act { it.extra(product.id) } }
        }
        ride.log.lastOrNull { e -> e.kind != LogKind.RETRACTED && ride.log.none { it.retracts == e.id } }?.let { last ->
            card("Vertippt?").button("Rückgängig: ${describe(ride, last)}", quiet = true) { act { it.undo() } }
        }
    }

    private fun item(ride: Ride, open: Open) {
        val item = open.item
        val now = open.isDue(ride.minute)
        val left = open.metersLeft
        val whenText = when {
            now -> "Jetzt dran"
            left != null && left > 0 -> "In ${Math.round(left / 100) / 10.0} km".replace('.', ',')
            else -> "In ${open.due - ride.minute} min"
        }
        card(whenText).apply {
            val count = chosenSips[item.id] ?: item.sips ?: 0
            addView(text(if (item.kind == PlanItemKind.DRINK) sips(count) else titleOf(item), 20f, bold = true))
            if (item.kind == PlanItemKind.EAT) help(detailOf(item))
            if (item.kind == PlanItemKind.WATER) return@apply help("Nur Wasser trinken. Keine Bestätigung nötig.")
            if (item.kind == PlanItemKind.DRINK) row(
                "−" to { chosenSips[item.id] = maxOf(1, count - 1); build() },
                "+" to { chosenSips[item.id] = count + 1; build() },
            )
            val word = when (item.kind) {
                PlanItemKind.DRINK -> "Getrunken"
                PlanItemKind.REFILL -> "Flasche aufgefüllt"
                else -> "Gegessen"
            }
            button(word) { act { it.confirm(item.id, chosenSips.remove(item.id)) } }
            row("Später" to { act { it.postpone(item.id) } }, "Auslassen" to { act { it.skip(item.id) } })
            if (item.kind == PlanItemKind.EAT) swaps(ride, open)
        }
    }

    private fun LinearLayout.swaps(ride: Ride, open: Open) {
        val item = open.item
        val later = ride.open().filter {
            it.item.kind == PlanItemKind.EAT && it.item.id != item.id && it.item.product?.id != item.product?.id
        }.distinctBy { it.item.product?.id }.take(3)
        val reserve = ride.reserve()
        if (later.isEmpty() && reserve.isEmpty()) return
        help("Tauschen gegen")
        for (product in reserve) button("Aus der Reserve: ${product.name}", quiet = true) { act { it.swapWithReserve(item.id, product.id) } }
        for (other in later) button("Später geplant: ${titleOf(other.item)} (Minute ${other.item.anchor.minute})", quiet = true) {
            act { it.swap(item.id, other.item.id) }
        }
    }

    private fun bottles(ride: Ride) {
        if (ride.plan.bottles.isEmpty()) return
        val states = ride.bottles()
        card("Flaschen").apply {
            ride.plan.bottles.forEachIndexed { index, bottle ->
                val state = states.getValue(bottle.id)
                val content = bottle.ingredients.joinToString(", ") { it.product.name }.ifEmpty { "Wasser" }
                addView(text("Flasche ${index + 1}: $content, etwa ${Math.round(state.fraction * 100)}\u00a0% voll", 16f, bold = true))
                help("Wie voll ist sie jetzt?")
                row(*listOf("voll" to 1.0, "¾" to 0.75, "½" to 0.5, "¼" to 0.25, "leer" to 0.0)
                    .map { (label, level) -> label to { act { it.level(bottle.id, level) } } }.toTypedArray())
                button("Aufgefüllt", quiet = true) { act { it.refill(bottle.id) } }
            }
        }
    }

    private fun describe(ride: Ride, entry: LogEntry): String {
        val item = ride.plan.items.firstOrNull { it.id == entry.itemId }
        val what = entry.product?.name ?: item?.product?.name
        return when (entry.kind) {
            LogKind.EATEN -> "gegessen, $what"
            LogKind.SIPS -> "getrunken, ${sips(entry.sips ?: 0)}"
            LogKind.LEVEL -> "Füllstand"
            LogKind.REFILLED -> "aufgefüllt"
            LogKind.SKIPPED -> "ausgelassen" + (what?.let { ", $it" } ?: "")
            LogKind.POSTPONED -> "später" + (what?.let { ", $it" } ?: "")
            LogKind.SWAPPED -> "getauscht"
            LogKind.RETRACTED -> ""
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun card(title: String): LinearLayout = column().apply {
        background = GradientDrawable().apply { setColor(getColor(R.color.card)); cornerRadius = dp(10).toFloat() }
        setPadding(dp(10), dp(8), dp(10), dp(10))
        addView(text(title, 16f, muted = true))
        page.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    private fun text(value: String, size: Float, bold: Boolean = false, muted: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(getColor(if (muted) R.color.muted else R.color.ink))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun LinearLayout.help(value: String) = addView(text(value, 15f, muted = true))

    private fun key(label: String, quiet: Boolean, tap: () -> Unit) = text(label, 17f, bold = true).apply {
        gravity = Gravity.CENTER
        minHeight = dp(48)
        setPadding(dp(4), dp(6), dp(4), dp(6))
        setTextColor(getColor(if (quiet) R.color.ink else R.color.on_accent))
        val face = GradientDrawable().apply { setColor(getColor(if (quiet) R.color.key else R.color.accent)); cornerRadius = dp(8).toFloat() }
        background = RippleDrawable(ColorStateList.valueOf(getColor(R.color.pressed)), face, null)
        isClickable = true
        isFocusable = true
        setOnClickListener { tap() }
    }

    private fun LinearLayout.button(label: String, quiet: Boolean = false, tap: () -> Unit) =
        addView(key(label, quiet, tap), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

    private fun LinearLayout.row(vararg keys: Pair<String, () -> Unit>) {
        val row = LinearLayout(context)
        keys.forEachIndexed { i, (label, tap) ->
            row.addView(key(label, true, tap), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(6) })
        }
        addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
    }
}
