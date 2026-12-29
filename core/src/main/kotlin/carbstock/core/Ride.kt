package carbstock.core

import java.util.Locale
import java.util.UUID
import kotlin.math.abs

/** "Later" moves an item this far. */
const val POSTPONE_MINUTES = 10
/** A water hint needs no answer and goes away by itself. */
private const val WATER_HINT_MINUTES = 5
/** A loaded route this much longer or shorter than the planned one is another route. */
private const val ROUTE_TOLERANCE = 0.05

/** An item still to be done: when (riding minute), and how far ahead if it hangs on a place. */
data class Open(val item: PlanItem, val due: Int, val metersLeft: Double? = null) {
    fun isDue(minute: Int) = if (metersLeft != null) metersLeft <= 0 && minute >= due else minute >= due
}

enum class RouteFit { NOT_WANTED, NO_ROUTE, OTHER_ROUTE, FITS }

/** Does the route on the bike computer belong to the plan? */
fun FuelPlan.fit(routeMeters: Double?, reversed: Boolean): RouteFit {
    val planned = distanceMeters
    return when {
        !builtWithRoute -> RouteFit.NOT_WANTED
        routeMeters == null -> RouteFit.NO_ROUTE
        reversed || (planned != null && abs(routeMeters - planned) > planned * ROUTE_TOLERANCE) -> RouteFit.OTHER_ROUTE
        else -> RouteFit.FITS
    }
}

fun german(v: Double): String = String.format(Locale.GERMANY, "%,d", Math.round(v))

/**
 * One ride along one plan. Everything follows from the plan, the log, the riding [minute] and, with a fitting route,
 * the place [meters] on it, so a restart only needs the saved log.
 */
class Ride(val plan: FuelPlan, log: List<LogEntry> = emptyList(), private val newId: () -> String = { UUID.randomUUID().toString() }) {
    var log = log
        private set
    var minute = 0
    var meters: Double? = null

    /** The plan's items plus, when the phone planned no drinking, the reminders that empty the bottles. */
    private val schedule = plan.copy(items = plan.items +
        if (plan.items.none { it.kind == PlanItemKind.DRINK }) plan.drinkMoments() else emptyList())

    private fun entries() = effective(log)

    /** The items as they are now, swaps applied. */
    private fun items(): List<PlanItem> {
        val items = schedule.items.associateByTo(LinkedHashMap()) { it.id }
        for (e in entries()) if (e.kind == LogKind.SWAPPED) {
            val item = items[e.itemId] ?: continue
            val other = items[e.otherItemId]
            if (other != null) {
                items[item.id] = item.copy(product = other.product, portions = other.portions)
                items[other.id] = other.copy(product = item.product, portions = item.portions)
            } else if (e.product != null) items[item.id] = item.copy(product = e.product, portions = e.portions)
        }
        return items.values.toList()
    }

    /** What is still to be done, earliest first. */
    fun open(): List<Open> {
        val entries = entries()
        val done = entries.filter { it.kind in setOf(LogKind.EATEN, LogKind.SIPS, LogKind.REFILLED, LogKind.SKIPPED) }
            .mapNotNull { it.itemId }.toSet()
        val postponed = entries.filter { it.kind == LogKind.POSTPONED }.associate { it.itemId to it.minute + POSTPONE_MINUTES }
        val eaten = entries.filter { it.kind == LogKind.EATEN && it.itemId != null }.associate { it.itemId!! to it.minute }
        val skipped = entries.filter { it.kind == LogKind.SKIPPED }.mapNotNull { it.itemId }.toSet()
        val items = items().map { item ->
            postponed[item.id]?.let { item.copy(anchor = PlanAnchor(it)) } ?: item
        }
        // something left out is not something eaten: it must not push the next one
        val delayed = schedule.copy(items = items.filter { it.id !in skipped }).dueMinutes(eaten)
        val gapFrom = eaten.values.maxOrNull()?.let { it + plan.minGapMinutes } ?: 0

        val open = items.filter { it.id !in done }.map { item ->
            val due = delayed[item.id] ?: item.anchor.minute.coerceAtLeast(0)
            val place = item.anchor.meters
            val at = meters
            if (place == null || at == null) Open(item, due)
            else {
                val left = (place - at).coerceAtLeast(0.0)
                val floor = if (item.kind == PlanItemKind.EAT && plan.delayMode == DelayMode.PROTECT_GAP) gapFrom else 0
                Open(item, if (left > 0) maxOf(due, floor) else floor, left)
            }
        }
        // a drink reminder nobody answered gives way to the next one; a water hint goes by itself
        val lastDrink = open.filter { it.item.kind == PlanItemKind.DRINK && it.isDue(minute) }.maxByOrNull { it.due }
        return open.filter {
            when (it.item.kind) {
                PlanItemKind.DRINK -> lastDrink == null || !it.isDue(minute) || it.item.id == lastDrink.item.id
                PlanItemKind.WATER -> minute < it.due + WATER_HINT_MINUTES
                else -> true
            }
        }.sortedBy { it.due }
    }

    fun next(vararg kinds: PlanItemKind): Open? = open().firstOrNull { kinds.isEmpty() || it.item.kind in kinds }

    private fun add(kind: LogKind, itemId: String? = null, product: PlanProduct? = null, portions: Double = 1.0,
                    bottleId: String? = null, sips: Int? = null, level: Double? = null,
                    ingredients: List<BottleIngredient> = emptyList(), otherItemId: String? = null, retracts: String? = null) {
        log = log + LogEntry(newId(), kind, minute, itemId, product, portions, bottleId, sips, level, ingredients, retracts, otherItemId)
    }

    /** Eaten, drunk or filled up, as planned; [sips] when more or fewer were taken. */
    fun confirm(itemId: String, sips: Int? = null) {
        val item = items().firstOrNull { it.id == itemId } ?: return
        when (item.kind) {
            PlanItemKind.EAT -> add(LogKind.EATEN, item.id, item.product, item.portions)
            PlanItemKind.DRINK -> add(LogKind.SIPS, item.id, bottleId = item.bottleId, sips = sips ?: item.sips)
            PlanItemKind.REFILL -> add(LogKind.REFILLED, item.id, bottleId = item.bottleId,
                ingredients = item.product?.let { listOf(BottleIngredient(it, item.portions)) }
                    ?: plan.bottle(item.bottleId)?.ingredients.orEmpty())
            PlanItemKind.WATER -> {}
        }
    }

    fun skip(itemId: String) = add(LogKind.SKIPPED, itemId)

    fun postpone(itemId: String) = add(LogKind.POSTPONED, itemId)

    /** Two items change places; the total stays. */
    fun swap(itemId: String, otherItemId: String) = add(LogKind.SWAPPED, itemId, otherItemId = otherItemId)

    fun swapWithReserve(itemId: String, productId: String) {
        val product = reserve().firstOrNull { it.id == productId } ?: return
        add(LogKind.SWAPPED, itemId, product)
    }

    /** The plan's reserve, less what was taken from it, plus what was swapped out. */
    fun reserve(): List<PlanProduct> {
        val stock = plan.reserve.flatMap { r -> List(Math.round(r.portions).toInt().coerceAtLeast(1)) { r.product } }.toMutableList()
        val items = schedule.items.associateByTo(LinkedHashMap()) { it.id }
        for (e in entries()) {
            val item = items[e.itemId]
            val other = items[e.otherItemId]
            if (e.kind == LogKind.SWAPPED && item != null && other != null) {
                items[item.id] = item.copy(product = other.product)
                items[other.id] = other.copy(product = item.product)
            } else if (e.kind == LogKind.SWAPPED && item != null && e.product != null) {
                stock.remove(stock.firstOrNull { it.id == e.product.id })
                item.product?.let(stock::add)
                items[item.id] = item.copy(product = e.product)
            } else if (e.kind == LogKind.EATEN && e.itemId == null) stock.remove(stock.firstOrNull { it.id == e.product?.id })
        }
        return stock.distinctBy { it.id }
    }

    /** Something from the reserve on top of the plan. */
    fun extra(productId: String) {
        val product = reserve().firstOrNull { it.id == productId } ?: return
        add(LogKind.EATEN, product = product)
    }

    fun level(bottleId: String, fraction: Double) = add(LogKind.LEVEL, bottleId = bottleId, level = fraction)

    fun refill(bottleId: String) =
        add(LogKind.REFILLED, bottleId = bottleId, ingredients = plan.bottle(bottleId)?.ingredients.orEmpty())

    val canUndo get() = entries().isNotEmpty()

    /** Takes the newest entry back that still counts. */
    fun undo() {
        entries().lastOrNull()?.let { add(LogKind.RETRACTED, retracts = it.id) }
    }

    fun bottles() = plan.bottleStates(log)
    val totals get() = plan.actual(log)

    fun targetCarbsG() = schedule.targetCarbsG(minute)
    fun targetSodiumMg() = schedule.targetSodiumMg(minute)
    val plannedCarbsG get() = schedule.targetCarbsG(Int.MAX_VALUE)
    val plannedSodiumMg get() = schedule.targetSodiumMg(Int.MAX_VALUE)

    /** For the description of the ride: what went in, nothing about the rider. */
    fun pasteText(): String {
        val t = totals
        val perHour = if (minute > 0) ", ${german(t.carbsG * 60 / minute)} g je Stunde" else ""
        val atLeast = if (t.sodium.isAtLeast) "mindestens " else ""
        return "Gegessen und getrunken: ${german(t.carbsG)} von ${german(targetCarbsG())} g Carbs$perHour, " +
            "$atLeast${german(t.sodium.mg)} mg Natrium"
    }
}
