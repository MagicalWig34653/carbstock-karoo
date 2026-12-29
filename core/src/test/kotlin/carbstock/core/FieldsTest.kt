package carbstock.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FieldsTest {
    private val gel = PlanProduct("gel", "Gel", carbsG = 40.0, packColor = "orange", hasCaffeine = true, sodiumMg = 0.0)
    private val bottle = PlanBottle("a", 750.0, listOf(BottleIngredient(gel.copy(carbsG = 80.0, packColor = "yellow", sodiumMg = 800.0), 1.0)))
    private val plan = FuelPlan(durationMinutes = 240, carbsPerHourG = 80.0, sodiumPerHourMg = 500.0, bottles = listOf(bottle),
        items = listOf(PlanItem("g", PlanItemKind.EAT, PlanAnchor(23), gel), PlanItem("h", PlanItemKind.EAT, PlanAnchor(160), gel)))

    private fun board(minute: Int, paused: Boolean = false) = Board.Riding(Ride(plan).also { it.minute = minute }, paused)

    @Test fun countdownThenNow() {
        val soon = content(Field.EAT, board(15))
        assertEquals("8" to "min", soon.value to soon.unit)
        assertEquals("Gel", soon.title)
        assertEquals("40 g Carbs · Koffein", soon.subtitle)
        assertEquals(FieldState.COUNTDOWN, soon.state)
        assertEquals("Nur Essen: Gel, Koffein, ohne Elektrolyte, 40 g Carbs · Koffein, in 8 Minuten", soon.spoken)
        val due = content(Field.EAT, board(23))
        assertEquals(FieldState.DUE, due.state)
        assertEquals("Jetzt", due.value)
        assertEquals("g", due.itemId)
        assertEquals("Gegessen", due.confirm)
    }

    @Test fun nextPutsFoodAndDrinkTogetherAndDrinkShowsTheBottle() {
        val next = content(Field.NEXT, board(12))
        assertEquals("3", next.value)
        assertEquals("Trinken", next.title)
        val drink = content(Field.DRINK, board(12))
        assertEquals(next.value, drink.value)
        assertTrue(drink.title.endsWith("Schlucke") || drink.title == "1 Schluck", drink.title)
        assertEquals("Flasche voll", drink.subtitle)
        assertEquals(Shape.BOTTLE, drink.pic!!.shape)
    }

    @Test fun amountsAgainstThePlanUntilNow() {
        val ride = Ride(plan).also { it.minute = 60 }
        ride.confirm("g")
        val carbs = content(Field.CARBS, Board.Riding(ride, false))
        assertEquals("40", carbs.value)
        assertEquals("von ${Math.round(ride.targetCarbsG())} g", carbs.subtitle)
        assertEquals("40 g", carbs.perHour)
        assertTrue(carbs.fill!! > 0 && carbs.marker!! > carbs.fill!! && carbs.marker!! < 1)
        val sodium = content(Field.SODIUM, Board.Riding(ride, false))
        assertEquals("0", sodium.value)
        assertTrue(sodium.subtitle.endsWith("mg"))
        assertNull(content(Field.CARBS, board(10)).perHour, "too early for a rate")
    }

    @Test fun thePlanListsWhatComesNext() {
        val list = content(Field.PLAN, board(20))
        assertEquals("Jetzt", list.rows.first().value)
        assertEquals(listOf("3 min"), list.rows.filter { it.name == "Gel" }.map { it.value })
        assertEquals(8, list.rows.size, "as many as the largest field can show")
    }

    @Test fun pauseNoPlanDoneAndAnUnknownVersionSaySo() {
        assertTrue(content(Field.NEXT, board(12, paused = true)).paused)
        assertEquals("Kein Plan", content(Field.CARBS, Board.NoPlan).title)
        assertEquals("Plan zu neu", content(Field.PLAN, Board.UnknownVersion).title)
        val done = content(Field.EAT, Board.Riding(Ride(plan).also { it.minute = 200; it.skip("g"); it.skip("h") }, false))
        assertEquals("Plan fertig", done.title)
        assertEquals("", done.value)
        for (field in Field.entries) for (board in listOf(Board.NoPlan, Board.UnknownVersion, board(0)))
            assertNotNull(content(field, board).spoken.ifEmpty { null }, "$field has a text to read out")
    }

    @Test fun aPlaceAheadIsCountedInKilometres() {
        val climb = plan.copy(builtWithRoute = true, items = listOf(PlanItem("c", PlanItemKind.EAT, PlanAnchor(30, 20_000.0), gel)))
        val ride = Ride(climb).also { it.minute = 25; it.meters = 17_600.0 }
        val eat = content(Field.EAT, Board.Riding(ride, false))
        assertEquals("2,4" to "km", eat.value to eat.unit)
    }
}
