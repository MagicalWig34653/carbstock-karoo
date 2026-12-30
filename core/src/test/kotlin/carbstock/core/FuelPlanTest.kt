package carbstock.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The shared cases of CarbStockCore, the same ones the Swift tests run (copy: tools/check-fixtures.sh). */
class FuelPlanTest {
    private fun resource(name: String) = javaClass.getResource("/carbstock-fixtures/$name")!!.readText()
    private val cases = JSONObject(resource("fuel-plan-cases.json"))

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun JSONArray.doubles() = (0 until length()).map { getDouble(it) }
    private fun close(a: Double, b: Double, tolerance: Double = 0.001) = assertTrue(abs(a - b) <= tolerance, "$a is not $b")

    private fun product(carbs: Double, sodium: Double? = 0.0, category: String = "gel", bicarbonate: Boolean = false, name: String = "Sample") =
        PlanProduct(id = name, name = name, category = category, hasBicarbonate = bicarbonate, carbsG = carbs, sodiumMg = sodium)

    private fun eat(id: String, minute: Int, product: PlanProduct) =
        PlanItem(id, PlanItemKind.EAT, PlanAnchor(minute), product)

    @Test fun targetAndActual() {
        for (c in cases.getJSONArray("targetActual").objects()) {
            val bottle = PlanBottle("b", 600.0, listOf(BottleIngredient(product(200.0), 1.0)))
            var items = c.getJSONArray("planned").doubles().mapIndexed { i, g -> eat("e$i", 45, product(g)) }
            items = items + c.getJSONArray("drinkMomentsG").doubles().indices.map {
                PlanItem("d$it", PlanItemKind.DRINK, PlanAnchor(15 * (it + 1)), bottleId = "b", sips = 1)
            } + eat("later", c.getInt("atMinute") + 1, product(40.0))
            val plan = FuelPlan(durationMinutes = 180, carbsPerHourG = 70.0, items = items, bottles = listOf(bottle))
            val eaten = c.getJSONArray("confirmed").doubles() + c.getJSONArray("extra").doubles()
            val log = eaten.mapIndexed { i, g -> LogEntry("x$i", LogKind.EATEN, 50, product = product(g)) } +
                (0 until c.getInt("drinksConfirmed")).map { LogEntry("s$it", LogKind.SIPS, 15 * (it + 1), bottleId = "b", sips = 1) }
            close(plan.targetCarbsG(c.getInt("atMinute")), c.getDouble("target"))
            close(plan.actual(log).carbsG, c.getDouble("actual"))
        }
    }

    @Test fun retractedEntriesDoNotCount() {
        val plan = FuelPlan(durationMinutes = 60, carbsPerHourG = 60.0)
        val eaten = LogEntry("1", LogKind.EATEN, 10, product = product(40.0))
        assertEquals(0.0, plan.actual(listOf(eaten, LogEntry("2", LogKind.RETRACTED, 11, retracts = "1"))).carbsG)
    }

    @Test fun bottles() {
        for (c in cases.getJSONArray("bottles").objects()) {
            val bottle = PlanBottle("b", c.getDouble("volumeMl"),
                listOf(BottleIngredient(product(c.getDouble("carbsPerPortionG")), c.getDouble("portions"))))
            val sip = c.getDouble("sipMl")
            close(bottle.carbsG, c.getDouble("contentG"))
            close(bottle.carbsPerSipG(sip), c.getDouble("perSipG"))
            val state = BottleState(bottle)
            for (step in c.getJSONArray("steps").objects()) {
                if (step.has("sips")) state.drink(step.getInt("sips"), sip)
                if (step.has("level")) state.level(step.getDouble("level"))
                if (step.has("refillPortions")) state.refill(listOf(BottleIngredient(
                    product(step.getDouble("refillCarbsPerPortionG")), step.getDouble("refillPortions"))))
                close(state.drunkCarbsG, step.getDouble("drunkG"))
                if (step.has("contentG")) close(state.remainingCarbsG, step.getDouble("contentG"))
                if (step.has("perSipG")) close(state.remainingCarbsG * sip / state.volumeMl, step.getDouble("perSipG"))
            }
        }
    }

    @Test fun refillKeepsSipsBeforeIt() {
        val state = BottleState(PlanBottle("b", 500.0, listOf(BottleIngredient(product(50.0), 1.0))))
        state.drink(5, 50.0)
        state.refill()
        close(state.drunkCarbsG, 25.0)
        close(state.remainingCarbsG, 25.0)
        assertEquals(500.0, state.remainingMl)
    }

    @Test fun drinkMomentsEmptyTheBottlesEvenly() {
        val full = PlanBottle("a", 750.0, listOf(BottleIngredient(product(80.0), 1.0)))
        val plan = FuelPlan(durationMinutes = 240, carbsPerHourG = 80.0,
            bottles = listOf(full, PlanBottle("water", 500.0), full.copy(id = "c")))
        val moments = plan.drinkMoments()
        assertEquals(50, moments.sumOf { it.sips ?: 0 })
        assertTrue(moments.all { it.anchor.minute % 15 == 0 && it.anchor.minute < 240 && it.bottleId != "water" })
        assertEquals(moments.size, moments.map { it.id }.toSet().size, "ids are unique and stable")
        assertEquals(moments, plan.drinkMoments())
        close(moments.sumOf { plan.carbsG(it) }, 160.0)
    }

    @Test fun delay() {
        val d = cases.getJSONObject("delay")
        val items = d.getJSONArray("planned").objects().map {
            eat(it.getString("name"), it.getInt("minute"), product(40.0, name = it.getString("name")))
        }
        for (c in d.getJSONArray("cases").objects()) {
            val plan = FuelPlan(durationMinutes = 240, carbsPerHourG = 60.0, delayMode = DelayMode.of(c.getString("mode")),
                minGapMinutes = d.getInt("minGapMinutes"), items = items)
            val due = plan.dueMinutes(mapOf(items[0].id to d.getInt("firstEatenAt")))
            val want = c.getJSONArray("due")
            assertEquals(listOf(want.getInt(0), want.getInt(1)), listOf(due[items[1].id], due[items[2].id]), c.getString("id"))
            assertNull(due[items[0].id])
        }
    }

    @Test fun saltAndBicarbonate() {
        val s = cases.getJSONObject("salt")
        val missing = Salt.shortfallMg(s.getDouble("targetPerHourMg"), s.getInt("durationMinutes"),
            s.getDouble("plannedPerHourMg") * s.getInt("durationMinutes") / 60)
        close(missing, s.getDouble("missingMg"))
        close(Salt.saltG(missing), s.getDouble("saltG"), 0.05)
        close(Salt.sodiumFromSaltMg(1.0), 390.0, 5.0)
        val b = cases.getJSONObject("bicarbonate")
        close(Salt.sodiumFromBicarbonateMg(b.getDouble("grams")), b.getDouble("sodiumMg"), 5.0)
    }

    @Test fun sodiumKeepsBicarbonateApartAndNamesUnknown() {
        val items = listOf(product(40.0, 280.0), product(30.0, null, name = "Bar"),
            product(0.0, 5470.0, "supplement", bicarbonate = true, name = "Bicarb"))
            .mapIndexed { i, p -> eat("$i", 30, p) }
        val total = FuelPlan(durationMinutes = 60, carbsPerHourG = 70.0, items = items).sodium
        assertEquals(280.0, total.mg)
        assertEquals(5470.0, total.bicarbonateMg)
        assertEquals(listOf("Bar"), total.unknown)
    }

    @Test fun suggestion() {
        for (c in cases.getJSONArray("suggestion").objects()) {
            fun number(key: String) = if (c.isNull(key)) null else c.getDouble(key)
            val plan = FuelPlan(durationMinutes = c.getInt("durationMinutes"), distanceMeters = number("distanceMeters"),
                elevationGainMeters = number("elevationGainMeters"), carbsPerHourG = c.getDouble("carbsPerHourG"),
                bottles = c.getJSONArray("bottleCarbsG").doubles().mapIndexed { i, g ->
                    PlanBottle("$i", 750.0, listOf(BottleIngredient(product(g), 1.0)))
                })
            val stock = listOf(Stock(product(40.0, name = "Gel"), 10), Stock(product(40.0, category = "bar", name = "Riegel"), 10))
            val result = suggest(plan, stock, flat = "bar", beforeClimb = "gel")
            val id = c.getString("id")
            val minutes = c.getJSONArray("minutes")
            assertEquals((0 until minutes.length()).map { minutes.getInt(it) }, result.items.map { it.anchor.minute }, id)
            close(result.items.sumOf { plan.carbsG(it) }, c.getDouble("totalG"))
            assertEquals(c.getDouble("missingG"), result.missingCarbsG, id)
            if (!c.isNull("category")) assertTrue(result.items.all { it.product!!.category == c.getString("category") }, id)
        }
    }

    @Test fun suggestionTakesEarliestExpiryAndReportsWhatIsMissing() {
        val plan = FuelPlan(durationMinutes = 180, carbsPerHourG = 60.0)
        val result = suggest(plan, listOf(Stock(product(40.0, name = "A"), 1, "2027-05-01"), Stock(product(40.0, name = "B"), 1, "2027-01-01")))
        assertEquals(listOf("B", "A"), result.items.map { it.product!!.name })
        assertEquals(100.0, result.missingCarbsG)
    }

    @Test fun suggestionKeepsPinnedItemsAndMovesOutOfDescentsIntoPauses() {
        val pinned = eat("p", 30, product(40.0)).copy(pinned = true)
        val plan = FuelPlan(durationMinutes = 240, builtWithRoute = true, carbsPerHourG = 40.0, items = listOf(pinned))
        val stock = listOf(Stock(product(40.0), 10))
        assertEquals(listOf(30, 53, 120, 187), suggest(plan, stock, avoid = listOf(40..50), pauses = listOf(150)).items.map { it.anchor.minute })
        assertEquals(listOf(30, 49, 130, 187), suggest(plan, stock, avoid = listOf(50..60), pauses = listOf(130)).items.map { it.anchor.minute })
    }

    @Test fun planFormatAndUnknownVersion() {
        val text = resource("fuel-plan-v1.json")
        val plan = FuelPlan.decode(text)
        assertEquals(2, plan.items.size)
        assertEquals(1, plan.bottles.size)
        assertEquals(DelayMode.PROTECT_GAP, plan.delayMode)
        assertEquals(215.0, plan.items.first().product!!.sodiumMg)
        assertNull(plan.items.last().product!!.sodiumMg)
        assertEquals(41000.0, plan.items.last().anchor.meters)
        val future = JSONObject(text).put("formatVersion", 2).toString()
        assertEquals(2, assertFailsWith<UnknownFormatVersion> { FuelPlan.decode(future) }.version)
        assertFailsWith<IllegalArgumentException> { FuelPlan.decode("{}") }
    }
}
