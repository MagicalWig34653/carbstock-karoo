package carbstock.core

import java.util.Locale

/** What the six data fields show (docs/konzept-karoo.md 7.2). One calculation for all of them; the app only draws. */

enum class Field(val typeId: String, val label: String) {
    NEXT("next", "Als Nächstes"), EAT("eat", "Nur Essen"), DRINK("drink", "Nur Trinken"),
    CARBS("carbs", "Carbs"), SODIUM("sodium", "Natrium"), PLAN("plan", "Plan")
}

enum class Shape(val spoken: String) {
    BOTTLE("Trinkflasche"), GEL("Gel"), BAR("Riegel"), CAPSULE("Kapsel"), FOOD("Essen"), WATER("Wassertropfen")
}

/** A drawn sign; [spoken] is its text to read out. */
data class Pic(val shape: Shape, val color: Int, val level: Double = 1.0, val caffeine: Boolean = false, val noElectrolytes: Boolean = false) {
    val spoken get() = listOfNotNull(shape.spoken, "Koffein".takeIf { caffeine }, "ohne Elektrolyte".takeIf { noElectrolytes }).joinToString(", ")
}

data class Row(val pic: Pic, val name: String, val value: String)

enum class FieldState { COUNTDOWN, DUE, MESSAGE, AMOUNT, LIST }

data class FieldContent(
    val field: Field,
    val state: FieldState,
    val pic: Pic? = null,
    /** The big number, "Jetzt", or empty. */
    val value: String = "",
    val unit: String = "",
    val title: String = "",
    val subtitle: String = "",
    val perHour: String? = null,
    /** Amount fields: bar filled up to here, the white line at the plan until now. Both 0..1 of the whole ride. */
    val fill: Double? = null,
    val marker: Double? = null,
    val rows: List<Row> = emptyList(),
    val paused: Boolean = false,
    /** The item the field stands for and the word on its button; null without one. */
    val itemId: String? = null,
    val confirm: String? = null,
    val spoken: String,
)

sealed class Board {
    data object NoPlan : Board()
    data object UnknownVersion : Board()
    /** [active]: a ride is recording or paused, so that something can be confirmed. */
    class Riding(val ride: Ride, val paused: Boolean, val active: Boolean = true) : Board()
}

/** Too early in a ride, a rate per hour says nothing. */
private const val RATE_FROM_MINUTE = 30

private val PACK_COLORS = mapOf(
    "yellow" to 0xffe100, "lime" to 0xe8ee2e, "mango" to 0xf2b513, "orange" to 0xff7a1a, "caramel" to 0xdb8b31,
    "peach" to 0xf3a486, "bloodOrange" to 0xc8431c, "strawberry" to 0xec6e6a, "pink" to 0xf778a2, "red" to 0xcc0e38,
    "cranberry" to 0x9f0240, "cherry" to 0x650420, "violet" to 0x6a3df0, "currant" to 0x4d2e65, "blue" to 0x1552cf,
    "navy" to 0x0c2545, "green" to 0x0a6b36, "apple" to 0x93c854, "vanilla" to 0xd5c57f, "nougat" to 0xddb482,
    "cola" to 0xa3411a, "chocolate" to 0x653b2a, "black" to 0x1c1c20, "white" to 0xf2f3f5,
)

private fun color(stored: String?, otherwise: Int): Int =
    PACK_COLORS[stored] ?: stored?.takeIf { it.length == 7 && it.startsWith("#") }?.drop(1)?.toIntOrNull(16) ?: otherwise

fun pic(product: PlanProduct?): Pic {
    val shape = when (product?.category) {
        "gel" -> Shape.GEL
        "bar" -> Shape.BAR
        "supplement" -> Shape.CAPSULE
        "drink" -> Shape.BOTTLE
        else -> Shape.FOOD
    }
    val normally = when (shape) {
        Shape.BAR -> 0x1552cf
        Shape.CAPSULE -> 0xf2f3f5
        else -> 0xff7a1a
    }
    return Pic(shape, color(product?.packColor, normally), caffeine = product?.hasCaffeine == true,
        noElectrolytes = product != null && product.sodiumMg == 0.0 && shape != Shape.BAR && shape != Shape.FOOD)
}

private fun bottlePic(ride: Ride, bottleId: String?): Pic {
    val bottle = ride.plan.bottle(bottleId) ?: ride.plan.bottles.firstOrNull()
    val content = bottle?.ingredients?.firstOrNull()?.product
    val level = bottle?.let { ride.bottles()[it.id]?.fraction } ?: 1.0
    return Pic(Shape.BOTTLE, color(content?.packColor, if (content == null) 0x6cc4ff else 0xffe100), level,
        caffeine = bottle?.ingredients?.any { it.product.hasCaffeine } == true,
        noElectrolytes = bottle != null && content != null && bottle.sodium.mg == 0.0)
}

private fun Ride.picOf(item: PlanItem) = when (item.kind) {
    PlanItemKind.EAT -> pic(item.product)
    PlanItemKind.WATER -> Pic(Shape.WATER, 0x6cc4ff)
    else -> bottlePic(this, item.bottleId)
}

fun sips(n: Int) = if (n == 1) "1 Schluck" else "$n Schlucke"

private fun fullness(level: Double) = when {
    level > 0.87 -> "Flasche voll"
    level > 0.62 -> "Flasche ¾ voll"
    level > 0.37 -> "Flasche halb voll"
    level > 0.07 -> "Flasche ¼ voll"
    else -> "Flasche leer"
}

fun titleOf(item: PlanItem) = when (item.kind) {
    PlanItemKind.EAT -> item.product?.name ?: "Essen"
    PlanItemKind.DRINK -> "Trinken"
    PlanItemKind.REFILL -> "Auffüllen"
    PlanItemKind.WATER -> "Nur Wasser"
}

fun detailOf(item: PlanItem): String = when (item.kind) {
    PlanItemKind.EAT -> {
        val p = item.product
        val amount = if (p == null) "" else if (p.carbsG > 0) "${german(p.carbsG * item.portions)} g Carbs"
        else p.sodiumMg?.let { "${german(it * item.portions)} mg Natrium" } ?: ""
        listOfNotNull(amount.ifEmpty { null }, "Koffein".takeIf { p?.hasCaffeine == true }).joinToString(" · ")
    }
    PlanItemKind.DRINK -> sips(item.sips ?: 0)
    PlanItemKind.REFILL -> "Flasche"
    PlanItemKind.WATER -> "trinken"
}

private fun confirmWord(kind: PlanItemKind) = when (kind) {
    PlanItemKind.EAT -> "Gegessen"
    PlanItemKind.DRINK -> "Getrunken"
    PlanItemKind.REFILL -> "Aufgefüllt"
    PlanItemKind.WATER -> null
}

/** How long or how far until an open item: "Jetzt", minutes, or kilometres to its place. */
private fun until(open: Open, minute: Int): Pair<String, String> {
    val left = open.metersLeft
    return when {
        open.isDue(minute) -> "Jetzt" to ""
        left != null && left > 0 -> String.format(Locale.GERMANY, "%.1f", left / 1000) to "km"
        else -> (open.due - minute).toString() to "min"
    }
}

private fun spokenUntil(value: String, unit: String) = when (unit) {
    "min" -> if (value == "1") "in 1 Minute" else "in $value Minuten"
    "km" -> "in $value Kilometern"
    else -> "jetzt"
}

private fun message(field: Field, title: String, subtitle: String, paused: Boolean = false, pic: Pic? = null) =
    FieldContent(field, FieldState.MESSAGE, pic, title = title, subtitle = subtitle, paused = paused,
        spoken = "${field.label}: $title. $subtitle")

fun content(field: Field, board: Board): FieldContent = when (board) {
    Board.NoPlan -> message(field, "Kein Plan", "In CarbStock laden")
    Board.UnknownVersion -> message(field, "Plan zu neu", "CarbStock aktualisieren")
    is Board.Riding -> when (field) {
        Field.NEXT -> upcoming(field, board)
        Field.EAT -> upcoming(field, board, PlanItemKind.EAT)
        Field.DRINK -> upcoming(field, board, PlanItemKind.DRINK, PlanItemKind.REFILL, PlanItemKind.WATER)
        Field.CARBS -> amount(field, board, board.ride.totals.carbsG, board.ride.targetCarbsG(), board.ride.plannedCarbsG, "g")
        Field.SODIUM -> board.ride.totals.sodium.let {
            amount(field, board, it.mg, board.ride.targetSodiumMg(), board.ride.plannedSodiumMg, "mg", it.isAtLeast,
                hasTarget = board.ride.plan.sodiumPerHourMg != null)
        }
        Field.PLAN -> list(field, board)
    }
}

private fun upcoming(field: Field, board: Board.Riding, vararg kinds: PlanItemKind): FieldContent {
    val ride = board.ride
    val open = ride.next(*kinds)
        ?: return message(field, "Plan fertig", "Alles erledigt", board.paused)
    val item = open.item
    val (value, unit) = until(open, ride.minute)
    val due = open.isDue(ride.minute)
    val pic = ride.picOf(item)
    var title = titleOf(item)
    var subtitle = detailOf(item)
    if (field == Field.DRINK && item.kind == PlanItemKind.DRINK) {
        title = sips(item.sips ?: 0)
        subtitle = fullness(pic.level)
    }
    return FieldContent(field, if (due) FieldState.DUE else FieldState.COUNTDOWN, pic, value, unit, title, subtitle,
        paused = board.paused, itemId = item.id, confirm = confirmWord(item.kind).takeIf { board.active },
        spoken = "${field.label}: " + listOfNotNull(pic.spoken, title.takeIf { it != pic.shape.spoken }, subtitle,
            spokenUntil(value, unit), "Pause".takeIf { board.paused }).joinToString(", "))
}

private fun amount(field: Field, board: Board.Riding, actual: Double, target: Double, planned: Double, unit: String,
                   atLeast: Boolean = false, hasTarget: Boolean = true): FieldContent {
    val minute = board.ride.minute
    val scale = maxOf(planned, actual, 1.0)
    val value = german(actual)
    val of = if (hasTarget) "von ${german(target)} $unit" else unit
    val rate = if (minute >= RATE_FROM_MINUTE) "${german(actual * 60 / minute)} $unit" else null
    return FieldContent(field, FieldState.AMOUNT, value = value, unit = unit,
        title = if (atLeast) "${field.label} mind." else field.label, subtitle = of, perHour = rate,
        fill = actual / scale, marker = if (hasTarget) target / scale else null, paused = board.paused,
        spoken = "${field.label}: ${if (atLeast) "mindestens " else ""}$value $of" + (rate?.let { ", $it je Stunde" } ?: ""))
}

private fun list(field: Field, board: Board.Riding): FieldContent {
    val ride = board.ride
    val open = ride.open()
    if (open.isEmpty()) return message(field, "Plan fertig", "Alles erledigt", board.paused)
    val rows = open.take(8).map {
        val (value, unit) = until(it, ride.minute)
        val name = if (it.item.kind == PlanItemKind.DRINK) sips(it.item.sips ?: 0) else titleOf(it.item)
        Row(ride.picOf(it.item), name, listOf(value, unit).joinToString(" ").trim())
    }
    val first = open.first()
    return FieldContent(field, FieldState.LIST, rows = rows, paused = board.paused,
        itemId = first.item.id.takeIf { first.isDue(ride.minute) },
        spoken = "Plan: " + rows.joinToString("; ") { "${it.pic.spoken}, ${it.name}, ${it.value}" })
}
