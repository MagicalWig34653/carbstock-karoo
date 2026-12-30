package carbstock.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Kotlin twin of CarbStockCore's FuelPlan.swift (CarbStock docs/konzept-karoo.md sections 3 to 5). The rules are changed
// there first; the shared test cases keep both sides equal. Times are whole minutes of riding time.

data class PlanProduct(
    val id: String,
    val name: String,
    val flavor: String? = null,
    val packColor: String? = null,
    val flavorColor: String? = null,
    /** Raw value of the iPhone's product category; an unknown one still loads. */
    val category: String = "gel",
    val hasCaffeine: Boolean = false,
    val hasBicarbonate: Boolean = false,
    val carbsG: Double,
    /** Per portion; null = unknown, never counted as 0. */
    val sodiumMg: Double? = null,
)

/** Sodium of several things. Bicarbonate has its own line and does not count towards the target. */
data class SodiumTotal(var mg: Double = 0.0, var bicarbonateMg: Double = 0.0, val unknown: MutableList<String> = mutableListOf()) {
    val isAtLeast get() = unknown.isNotEmpty()

    fun add(product: PlanProduct, portions: Double) {
        val each = product.sodiumMg
        if (each == null) {
            if (product.name !in unknown) unknown += product.name
        } else if (product.hasBicarbonate) bicarbonateMg += each * portions
        else mg += each * portions
    }
}

object Salt {
    private const val SODIUM_SHARE = 22.99 / 58.44
    private const val BICARBONATE_SODIUM_SHARE = 22.99 / 84.007
    fun sodiumFromSaltMg(saltG: Double) = saltG * 1000 * SODIUM_SHARE
    fun sodiumFromBicarbonateMg(g: Double) = g * 1000 * BICARBONATE_SODIUM_SHARE
    fun saltG(sodiumMg: Double) = sodiumMg / (1000 * SODIUM_SHARE)
    fun shortfallMg(targetPerHourMg: Double, durationMinutes: Int, plannedMg: Double) =
        max(0.0, targetPerHourMg * durationMinutes / 60 - plannedMg)
}

data class BottleIngredient(val product: PlanProduct, val portions: Double)

/** No ingredients = water. */
data class PlanBottle(val id: String, val volumeMl: Double, val ingredients: List<BottleIngredient> = emptyList(), val saltG: Double = 0.0) {
    val carbsG get() = ingredients.sumOf { it.product.carbsG * it.portions }
    val sodium: SodiumTotal
        get() = SodiumTotal(mg = Salt.sodiumFromSaltMg(saltG)).also { total -> ingredients.forEach { total.add(it.product, it.portions) } }

    fun carbsPerSipG(sipMl: Double) = if (volumeMl > 0) carbsG * sipMl / volumeMl else 0.0
}

/** What is in one bottle during the ride. Sips are an estimate; a reported level replaces it since the last fill or level. */
class BottleState(bottle: PlanBottle) {
    val volumeMl = bottle.volumeMl
    var remainingMl = bottle.volumeMl
        private set
    var remainingCarbsG = bottle.carbsG
        private set
    var remainingSodiumMg = bottle.sodium.mg
        private set
    private var settledCarbsG = 0.0
    private var settledSodiumMg = 0.0
    private var sippedMl = 0.0

    private fun share(ml: Double) = if (remainingMl > 0) min(1.0, max(0.0, ml / remainingMl)) else 0.0
    val drunkCarbsG get() = settledCarbsG + remainingCarbsG * share(sippedMl)
    val drunkSodiumMg get() = settledSodiumMg + remainingSodiumMg * share(sippedMl)

    /** How full it is right now, sips counted. */
    val fraction get() = if (volumeMl > 0) (remainingMl - sippedMl) / volumeMl else 0.0

    fun drink(sips: Int, sipMl: Double) {
        sippedMl = max(0.0, min(remainingMl, sippedMl + sips * sipMl))
    }

    /** [fraction] of the bottle that is still full. */
    fun level(fraction: Double) {
        val left = min(remainingMl, max(0.0, fraction) * volumeMl)
        val gone = share(remainingMl - left)
        settledCarbsG += remainingCarbsG * gone
        settledSodiumMg += remainingSodiumMg * gone
        remainingCarbsG *= 1 - gone
        remainingSodiumMg *= 1 - gone
        remainingMl = left
        sippedMl = 0.0
    }

    /** Rest plus the new ingredients, topped up to full. */
    fun refill(ingredients: List<BottleIngredient> = emptyList(), saltG: Double = 0.0) {
        level(fraction)
        val added = PlanBottle("", volumeMl, ingredients, saltG)
        remainingCarbsG += added.carbsG
        remainingSodiumMg += added.sodium.mg
        remainingMl = volumeMl
    }
}

/** Riding time, or a place on the route that also carries its planned time. */
data class PlanAnchor(val minute: Int, val meters: Double? = null)

enum class PlanItemKind { EAT, DRINK, REFILL, WATER }

data class PlanItem(
    val id: String,
    val kind: PlanItemKind,
    val anchor: PlanAnchor,
    val product: PlanProduct? = null,
    val portions: Double = 1.0,
    val bottleId: String? = null,
    val sips: Int? = null,
    val pinned: Boolean = false,
)

enum class DelayMode(val code: String) {
    PROTECT_GAP("protectGap"), FIXED("fixed"), SHIFT_ALL("shiftAll");

    companion object {
        fun of(code: String) = entries.first { it.code == code }
    }
}

enum class LogKind { EATEN, SIPS, LEVEL, REFILLED, SKIPPED, RETRACTED, POSTPONED, SWAPPED }

/** Like stock movements, log entries are never changed, only retracted. */
data class LogEntry(
    val id: String,
    val kind: LogKind,
    val minute: Int,
    val itemId: String? = null,
    val product: PlanProduct? = null,
    val portions: Double = 1.0,
    val bottleId: String? = null,
    val sips: Int? = null,
    val level: Double? = null,
    val ingredients: List<BottleIngredient> = emptyList(),
    val retracts: String? = null,
    /** Swap of two items of the plan. */
    val otherItemId: String? = null,
)

data class RideTotals(val carbsG: Double, val sodium: SodiumTotal)

/** The entries that still count. */
fun effective(log: List<LogEntry>): List<LogEntry> {
    val retracted = log.mapNotNull { it.retracts }.toSet()
    return log.filter { it.kind != LogKind.RETRACTED && it.id !in retracted }
}

class UnknownFormatVersion(val version: Int) : IllegalArgumentException("plan format $version is not known")

data class FuelPlan(
    val id: String = "",
    val revision: Int = 1,
    val title: String = "",
    val durationMinutes: Int,
    val distanceMeters: Double? = null,
    /** null = unknown, not 0. */
    val elevationGainMeters: Double? = null,
    val builtWithRoute: Boolean = false,
    val carbsPerHourG: Double,
    val sodiumPerHourMg: Double? = null,
    val sipMl: Double = 30.0,
    val drinkIntervalMinutes: Int = 15,
    val delayMode: DelayMode = DelayMode.PROTECT_GAP,
    val minGapMinutes: Int = 20,
    val items: List<PlanItem> = emptyList(),
    val bottles: List<PlanBottle> = emptyList(),
    val reserve: List<BottleIngredient> = emptyList(),
) {
    val sodium: SodiumTotal
        get() {
            val total = SodiumTotal()
            for (item in items) if (item.kind == PlanItemKind.EAT && item.product != null) total.add(item.product, item.portions)
            for (bottle in bottles) {
                val content = bottle.sodium
                total.mg += content.mg
                total.bicarbonateMg += content.bicarbonateMg
                total.unknown += content.unknown.filter { it !in total.unknown }
            }
            return total
        }

    fun bottle(id: String?) = bottles.firstOrNull { it.id == id }

    /** Carbs of an item: what is eaten, or the planned sips from its bottle. A refill counts when it is drunk. */
    fun carbsG(item: PlanItem): Double = when (item.kind) {
        PlanItemKind.EAT -> (item.product?.carbsG ?: 0.0) * item.portions
        PlanItemKind.DRINK -> bottle(item.bottleId)?.let { it.carbsPerSipG(sipMl) * (item.sips ?: 0) } ?: 0.0
        else -> 0.0
    }

    fun sodiumMg(item: PlanItem): Double = when (item.kind) {
        PlanItemKind.EAT -> item.product?.takeIf { !it.hasBicarbonate }?.sodiumMg?.times(item.portions) ?: 0.0
        PlanItemKind.DRINK -> bottle(item.bottleId)?.takeIf { it.volumeMl > 0 }
            ?.let { it.sodium.mg * sipMl / it.volumeMl * (item.sips ?: 0) } ?: 0.0
        else -> 0.0
    }

    /** Target: everything due up to [minute], planned sips included. */
    fun targetCarbsG(minute: Int) = items.filter { it.anchor.minute <= minute }.sumOf { carbsG(it) }

    fun targetSodiumMg(minute: Int) = items.filter { it.anchor.minute <= minute }.sumOf { sodiumMg(it) }

    /** Drink reminders: every [drinkIntervalMinutes] with the sips that empty the bottles evenly over the ride. */
    fun drinkMoments(): List<PlanItem> {
        if (drinkIntervalMinutes <= 0 || sipMl <= 0) return emptyList()
        val times = (drinkIntervalMinutes until durationMinutes step drinkIntervalMinutes).toList()
        if (times.isEmpty()) return emptyList()
        val sipsPerBottle = bottles.map { if (it.carbsG > 0) (it.volumeMl / sipMl).toInt() else 0 }
        val total = sipsPerBottle.sum()
        if (total <= 0) return emptyList()
        val moments = mutableListOf<PlanItem>()
        var bottle = 0
        var usedOfBottle = 0
        var given = 0
        times.forEachIndexed { index, minute ->
            var open = total * (index + 1) / times.size - given
            given += open
            while (open > 0) {
                val take = min(open, sipsPerBottle[bottle] - usedOfBottle)
                if (take > 0) {
                    moments += PlanItem("drink-$minute-$bottle", PlanItemKind.DRINK, PlanAnchor(minute), portions = 0.0,
                        bottleId = bottles[bottle].id, sips = take)
                    open -= take
                    usedOfBottle += take
                }
                if (usedOfBottle >= sipsPerBottle[bottle]) {
                    bottle++
                    usedOfBottle = 0
                }
            }
        }
        return moments
    }

    /** When the open eat items are due, given what was actually eaten (item id to riding minute). */
    fun dueMinutes(eaten: Map<String, Int>): Map<String, Int> {
        val result = linkedMapOf<String, Int>()
        var lastEaten: Int? = null
        var delay = 0
        for (item in items.filter { it.kind == PlanItemKind.EAT && it.anchor.minute >= 0 }.sortedBy { it.anchor.minute }) {
            val at = eaten[item.id]
            if (at != null) {
                lastEaten = at
                delay = max(0, at - item.anchor.minute)
                continue
            }
            var due = item.anchor.minute
            when (delayMode) {
                DelayMode.FIXED -> {}
                DelayMode.SHIFT_ALL -> due += delay
                DelayMode.PROTECT_GAP -> lastEaten?.let { due = max(due, it + minGapMinutes) }
            }
            result[item.id] = due
            lastEaten = due
        }
        return result
    }

    /** Actual: confirmed food plus what left the bottles. */
    fun actual(log: List<LogEntry>): RideTotals {
        var carbs = 0.0
        val sodium = SodiumTotal()
        for (entry in effective(log)) if (entry.kind == LogKind.EATEN && entry.product != null) {
            carbs += entry.product.carbsG * entry.portions
            sodium.add(entry.product, entry.portions)
        }
        for (state in bottleStates(log).values) {
            carbs += state.drunkCarbsG
            sodium.mg += state.drunkSodiumMg
        }
        return RideTotals(carbs, sodium)
    }

    fun bottleStates(log: List<LogEntry>): Map<String, BottleState> {
        val states = bottles.associate { it.id to BottleState(it) }
        for (entry in effective(log)) {
            val state = states[entry.bottleId] ?: continue
            when (entry.kind) {
                LogKind.SIPS -> state.drink(entry.sips ?: 0, sipMl)
                LogKind.LEVEL -> state.level(entry.level ?: 0.0)
                LogKind.REFILLED -> state.refill(entry.ingredients)
                else -> {}
            }
        }
        return states
    }

    companion object {
        const val FORMAT_VERSION = 1

        /** Unknown fields are ignored; an unknown `formatVersion` is refused. */
        fun decode(text: String): FuelPlan = try {
            val o = JSONObject(text)
            val version = o.getInt("formatVersion")
            if (version != FORMAT_VERSION) throw UnknownFormatVersion(version)
            FuelPlan(
                id = o.getString("id"),
                revision = o.getInt("revision"),
                title = o.getString("title"),
                durationMinutes = o.getInt("durationMinutes"),
                distanceMeters = o.number("distanceMeters"),
                elevationGainMeters = o.number("elevationGainMeters"),
                builtWithRoute = o.getBoolean("builtWithRoute"),
                carbsPerHourG = o.getDouble("carbsPerHourG"),
                sodiumPerHourMg = o.number("sodiumPerHourMg"),
                sipMl = o.getDouble("sipMl"),
                drinkIntervalMinutes = o.getInt("drinkIntervalMinutes"),
                delayMode = DelayMode.of(o.getString("delayMode")),
                minGapMinutes = o.getInt("minGapMinutes"),
                items = o.getJSONArray("items").map(::item),
                bottles = o.getJSONArray("bottles").map { b ->
                    PlanBottle(b.getString("id"), b.getDouble("volumeMl"), b.getJSONArray("ingredients").map(::ingredient), b.getDouble("saltG"))
                },
                reserve = o.getJSONArray("reserve").map(::ingredient),
            )
        } catch (e: JSONException) {
            throw IllegalArgumentException("not a fuel plan", e)
        } catch (e: NoSuchElementException) {
            throw IllegalArgumentException("not a fuel plan", e)
        }

        private fun item(o: JSONObject) = PlanItem(
            id = o.getString("id"),
            kind = PlanItemKind.valueOf(o.getString("kind").uppercase()),
            anchor = o.getJSONObject("anchor").let { PlanAnchor(it.getInt("minute"), it.number("meters")) },
            product = o.optJSONObject("product")?.let(::product),
            portions = o.getDouble("portions"),
            bottleId = o.text("bottleID"),
            sips = o.number("sips")?.roundToInt(),
            pinned = o.optBoolean("isPinned"),
        )
    }
}

// --- JSON, shared with the ride log

fun <T> JSONArray.map(read: (JSONObject) -> T): List<T> = (0 until length()).map { read(getJSONObject(it)) }

fun JSONObject.number(key: String): Double? = if (isNull(key)) null else getDouble(key)

fun JSONObject.text(key: String): String? = if (isNull(key)) null else getString(key)

fun ingredient(o: JSONObject) = BottleIngredient(product(o.getJSONObject("product")), o.getDouble("portions"))

fun product(o: JSONObject) = PlanProduct(
    id = o.getString("id"), name = o.getString("name"), flavor = o.text("flavor"), packColor = o.text("packColor"),
    flavorColor = o.text("flavorColor"), category = o.getString("category"), hasCaffeine = o.getBoolean("hasCaffeine"),
    hasBicarbonate = o.getBoolean("hasBicarbonate"), carbsG = o.getDouble("carbsG"), sodiumMg = o.number("sodiumMg"),
)

fun PlanProduct.json(): JSONObject = JSONObject().put("id", id).put("name", name).putOpt("flavor", flavor)
    .putOpt("packColor", packColor).putOpt("flavorColor", flavorColor).put("category", category)
    .put("hasCaffeine", hasCaffeine).put("hasBicarbonate", hasBicarbonate).put("carbsG", carbsG).putOpt("sodiumMg", sodiumMg)

fun List<LogEntry>.json(): String = JSONArray().also { all ->
    for (e in this) all.put(JSONObject().put("id", e.id).put("kind", e.kind.name).put("minute", e.minute)
        .putOpt("itemID", e.itemId).putOpt("product", e.product?.json()).put("portions", e.portions)
        .putOpt("bottleID", e.bottleId).putOpt("sips", e.sips).putOpt("level", e.level)
        .put("ingredients", JSONArray(e.ingredients.map { JSONObject().put("product", it.product.json()).put("portions", it.portions) }))
        .putOpt("retracts", e.retracts).putOpt("otherItemID", e.otherItemId))
}.toString()

fun parseLog(text: String): List<LogEntry> = JSONArray(text).map { o ->
    LogEntry(o.getString("id"), LogKind.valueOf(o.getString("kind")), o.getInt("minute"), o.text("itemID"),
        o.optJSONObject("product")?.let(::product), o.getDouble("portions"), o.text("bottleID"),
        o.number("sips")?.roundToInt(), o.number("level"), o.getJSONArray("ingredients").map(::ingredient),
        o.text("retracts"), o.text("otherItemID"))
}

// --- Automatic suggestion (section 5), the twin of FuelSuggestion.swift; the bike computer only shares its test cases.

private const val MARGIN_MINUTES = 20
private const val PAUSE_REACH_MINUTES = 15
private const val HILLY_METERS_PER_KM = 10.0

/** [expiry] as yyyy-MM-dd, null = unknown. */
data class Stock(val product: PlanProduct, val portions: Int, val expiry: String? = null)

data class Suggestion(val items: List<PlanItem>, val missingCarbsG: Double)

fun suggest(plan: FuelPlan, stock: List<Stock>, flat: String? = null, beforeClimb: String? = null,
            avoid: List<IntRange> = emptyList(), pauses: List<Int> = emptyList()): Suggestion {
    val pinned = plan.items.filter { it.pinned && it.kind == PlanItemKind.EAT }
    var open = plan.carbsPerHourG * plan.durationMinutes / 60 - plan.bottles.sumOf { it.carbsG } - pinned.sumOf { plan.carbsG(it) }
    val gain = plan.elevationGainMeters
    val distance = plan.distanceMeters
    val hilly = gain != null && distance != null && distance > 0 && gain / (distance / 1000) >= HILLY_METERS_PER_KM
    val liked = if (hilly && !plan.builtWithRoute) beforeClimb else flat
    // Preference first, then first expired first out; unknown expiry last.
    val ordered = stock.filter { it.portions > 0 && it.product.carbsG > 0 }
        .sortedWith(compareBy<Stock> { it.product.category != liked }.thenBy { it.expiry ?: "9999" }.thenBy { it.product.name })

    val span = plan.durationMinutes - 2 * MARGIN_MINUTES
    val slots = if (plan.minGapMinutes > 0) max(0, span / plan.minGapMinutes) else span
    val chosen = mutableListOf<PlanProduct>()
    for (entry in ordered) {
        var left = entry.portions
        // Another portion as long as at least half of it is still wanted.
        while (left > 0 && chosen.size < slots && open >= entry.product.carbsG / 2) {
            chosen += entry.product
            open -= entry.product.carbsG
            left--
        }
    }
    val part = if (chosen.isEmpty()) 0.0 else span.toDouble() / chosen.size
    val items = chosen.mapIndexed { index, product ->
        var minute = MARGIN_MINUTES + (part * (index + 0.5)).roundToInt()
        val pause = pauses.minByOrNull { abs(it - minute) }
        val range = avoid.firstOrNull { minute in it }
        if (pause != null && abs(pause - minute) <= PAUSE_REACH_MINUTES) minute = pause
        // before or after it, whichever is nearer
        else if (range != null) minute = if (minute - range.first <= range.last - minute) range.first - 1 else range.last + 1
        PlanItem("s$index", PlanItemKind.EAT, PlanAnchor(minute), product)
    }
    return Suggestion((pinned + items).sortedBy { it.anchor.minute }, max(0.0, open))
}
