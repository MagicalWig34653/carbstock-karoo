package carbstock.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuestionTest {
    @Test fun keysHaveNoEffectInTheFirstSecond() {
        val q = DrinkQuestion(openedAtMs = 5_000, sips = 2)
        assertFalse(q.press(Key.YES, 5_999))
        assertFalse(q.press(Key.PLUS, 5_500))
        assertNull(q.answer)
        assertEquals(2, q.sips)
        assertTrue(q.press(Key.YES, 6_000))
        assertEquals(Answer.YES, q.answer)
    }

    @Test fun plusAndMinusChangeTheSipsButNeverBelowOne() {
        val q = DrinkQuestion(0, 2)
        q.press(Key.PLUS, 2_000)
        assertEquals(3, q.sips)
        repeat(5) { q.press(Key.MINUS, 3_000) }
        assertEquals(1, q.sips)
        assertNull(q.answer)
    }

    @Test fun noAnswerAfterTenSecondsIsNotANo() {
        val q = DrinkQuestion(0, 2)
        assertFalse(q.expire(9_999))
        assertTrue(q.expire(10_000))
        assertEquals(Answer.NONE, q.answer)
        assertFalse(q.press(Key.YES, 10_001))
        assertEquals(Answer.NONE, q.answer)
    }

    @Test fun anAnswerStays() {
        val q = DrinkQuestion(0, 2)
        q.press(Key.NO, 2_000)
        assertFalse(q.press(Key.YES, 3_000))
        assertFalse(q.expire(20_000))
        assertEquals(Answer.NO, q.answer)
    }

    @Test fun theFourHardwareKeysFollowTheirCorners() {
        assertEquals(Key.MINUS, Key.of(260)) // top left
        assertEquals(Key.PLUS, Key.of(261)) // top right
        assertEquals(Key.NO, Key.of(4)) // bottom left
        assertEquals(Key.YES, Key.of(262)) // bottom right
        assertNull(Key.of(24))
    }

    @Test fun notAskedWhileStandingOrShortlyBeforeATurn() {
        assertEquals(Held.STANDING, heldBack(speedMps = 0.3, distanceToTurnM = null))
        assertEquals(Held.TURN_AHEAD, heldBack(speedMps = 7.0, distanceToTurnM = 150.0))
        assertNull(heldBack(speedMps = 7.0, distanceToTurnM = 800.0))
        // nothing known: ask
        assertNull(heldBack(null, null))
    }
}
