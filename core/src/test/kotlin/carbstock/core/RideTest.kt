package carbstock.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RideTest {
    private val gel = PlanProduct("gel", "Gel", category = "gel", carbsG = 40.0, sodiumMg = 100.0)
    private val bar = PlanProduct("bar", "Riegel", category = "bar", carbsG = 30.0, sodiumMg = 50.0)
    private val extra = PlanProduct("cola", "Cola-Gel", carbsG = 22.0, hasCaffeine = true, sodiumMg = 0.0)
    private val bottle = PlanBottle("a", 600.0, listOf(BottleIngredient(gel.copy(carbsG = 100.0, sodiumMg = 600.0), 1.0)))

    private fun eat(id: String, minute: Int, p: PlanProduct, meters: Double? = null) =
        PlanItem(id, PlanItemKind.EAT, PlanAnchor(minute, meters), p)

    private val plan = FuelPlan(
        durationMinutes = 120, carbsPerHourG = 70.0, sodiumPerHourMg = 500.0, bottles = listOf(bottle),
        items = listOf(eat("g", 25, gel), eat("r", 70, bar), PlanItem("w", PlanItemKind.WATER, PlanAnchor(27))),
        reserve = listOf(BottleIngredient(extra, 1.0)),
    )

    private fun ride(minute: Int = 0, plan: FuelPlan = this.plan) = Ride(plan).also { it.minute = minute }

    @Test fun theNextItemIsTheEarliestOfFoodAndDrink() {
        val r = ride()
        assertEquals("drink-15-0", r.next()!!.item.id)
        assertEquals("g", r.next(PlanItemKind.EAT)!!.item.id)
        assertEquals(25, r.next(PlanItemKind.EAT)!!.due)
        assertFalse(r.next()!!.isDue(r.minute))
        r.minute = 15
        assertTrue(r.next()!!.isDue(r.minute))
    }

    @Test fun aMissedDrinkReminderLapsesWhenTheNextOneIsDue() {
        val r = ride(31)
        val drinks = r.open().filter { it.item.kind == PlanItemKind.DRINK && it.isDue(r.minute) }
        assertEquals(listOf("drink-30-0"), drinks.map { it.item.id })
    }

    @Test fun aWaterHintNeedsNoAnswerAndLapses() {
        assertTrue(ride(28).open().any { it.item.id == "w" })
        assertFalse(ride(32).open().any { it.item.id == "w" })
    }

    @Test fun confirmingCountsAndCanBeTakenBack() {
        val r = ride(26)
        r.confirm("g")
        assertEquals(40.0, r.totals.carbsG)
        assertNull(r.open().firstOrNull { it.item.id == "g" })
        val drink = r.next(PlanItemKind.DRINK)!!.item
        r.confirm(drink.id, sips = 3)
        assertEquals(40.0 + 3 * 5.0, r.totals.carbsG, 0.001)
        r.undo()
        assertEquals(40.0, r.totals.carbsG)
        r.undo()
        assertEquals(0.0, r.totals.carbsG)
        assertFalse(r.canUndo)
    }

    @Test fun eatingLateProtectsTheGapToTheNextItem() {
        val r = ride(60)
        r.confirm("g")
        assertEquals(80, r.next(PlanItemKind.EAT)!!.due)
    }

    @Test fun laterPostponesByTenMinutesAndSkippedDoesNotCountAsEating() {
        val r = ride(26)
        r.postpone("g")
        assertEquals(36, r.next(PlanItemKind.EAT)!!.due)
        r.skip("g")
        assertEquals("r", r.next(PlanItemKind.EAT)!!.item.id)
        assertEquals(70, r.next(PlanItemKind.EAT)!!.due)
        assertTrue(r.targetCarbsG() >= 40.0, "what was left out is missing against the plan")
    }

    @Test fun swappingTwoItemsKeepsTheTotalAndTheTimes() {
        val r = ride(20)
        r.swap("g", "r")
        assertEquals("Riegel", r.next(PlanItemKind.EAT)!!.item.product!!.name)
        assertEquals(25, r.next(PlanItemKind.EAT)!!.due)
        assertEquals("Gel", r.open().first { it.item.id == "r" }.item.product!!.name)
    }

    @Test fun swappingWithTheReservePutsTheReplacedProductThere() {
        val r = ride(20)
        assertEquals(listOf("Cola-Gel"), r.reserve().map { it.name })
        val planned = ride(25).targetCarbsG()
        r.swapWithReserve("g", "cola")
        assertEquals("Cola-Gel", r.next(PlanItemKind.EAT)!!.item.product!!.name)
        assertEquals(listOf("Gel"), r.reserve().map { it.name })
        assertEquals(planned, r.also { it.minute = 25 }.targetCarbsG(), "the target stays as planned")
    }

    @Test fun extraFoodLevelAndRefill() {
        val r = ride(10)
        r.extra("cola")
        assertEquals(22.0, r.totals.carbsG)
        r.level("a", 0.5)
        assertEquals(22.0 + 50.0, r.totals.carbsG, 0.001)
        r.refill("a")
        assertEquals(1.0, r.bottles().getValue("a").fraction)
        assertEquals(150.0, r.bottles().getValue("a").remainingCarbsG, 0.001)
    }

    @Test fun aPlaceOnTheRouteCountsOnlyWithTheRoute() {
        val climb = plan.copy(builtWithRoute = true, distanceMeters = 60_000.0, items = listOf(eat("c", 25, gel, meters = 20_000.0)))
        val r = ride(30, climb)
        r.meters = 17_600.0
        val before = r.next(PlanItemKind.EAT)!!
        assertEquals(2_400.0, before.metersLeft)
        assertFalse(before.isDue(30))
        r.meters = 20_050.0
        assertTrue(r.next(PlanItemKind.EAT)!!.isDue(30))
        r.meters = null
        assertTrue(r.next(PlanItemKind.EAT)!!.isDue(30), "off the route it runs by riding time")
        r.minute = 20
        assertFalse(r.next(PlanItemKind.EAT)!!.isDue(20))
    }

    @Test fun routeMatchesByLengthAndDirection() {
        val p = plan.copy(builtWithRoute = true, distanceMeters = 60_000.0)
        assertEquals(RouteFit.FITS, p.fit(61_000.0, reversed = false))
        assertEquals(RouteFit.OTHER_ROUTE, p.fit(75_000.0, reversed = false))
        assertEquals(RouteFit.OTHER_ROUTE, p.fit(60_000.0, reversed = true))
        assertEquals(RouteFit.NO_ROUTE, p.fit(null, reversed = false))
        assertEquals(RouteFit.NOT_WANTED, plan.fit(60_000.0, reversed = false))
    }

    @Test fun theTextToPasteNamesCarbsPerHourAndSodium() {
        val r = ride(60)
        r.confirm("g")
        r.extra("cola")
        assertEquals("Gegessen und getrunken: 62 von ${Math.round(r.targetCarbsG())} g Carbs, 62 g je Stunde, 100 mg Natrium", r.pasteText())
        val long = ride(120, plan.copy(items = listOf(eat("x", 10, gel.copy(carbsG = 320.0, sodiumMg = null, name = "X")))))
        long.confirm("x")
        assertTrue(long.pasteText().contains("320 von"), long.pasteText())
        assertTrue(long.pasteText().contains("mindestens 0 mg Natrium"), long.pasteText())
        assertEquals("1.900", german(1900.0))
    }

    @Test fun theLogSurvivesARestart() {
        val r = ride(26)
        r.confirm("g")
        r.swapWithReserve("r", "cola")
        val again = Ride(plan, parseLog(r.log.json())).also { it.minute = 26 }
        assertEquals(r.log, again.log)
        assertEquals(r.open(), again.open())
    }
}
