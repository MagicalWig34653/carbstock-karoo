package carbstock.core

import kotlin.test.Test
import kotlin.test.assertEquals

class PauseTest {
    @Test fun rideTimeThatStaysPutStoodStill() = assertEquals(PauseCheck.STOOD_STILL, checkPause(125_000.0, 125_000.0, 9_000))

    @Test fun rideTimeThatMovedRanOn() = assertEquals(PauseCheck.RAN_ON, checkPause(125_000.0, 131_000.0, 9_000))

    @Test fun aShortPauseProvesNothing() = assertEquals(PauseCheck.TOO_SHORT, checkPause(125_000.0, 125_000.0, 5_000))

    @Test fun withoutValuesNothingIsClaimed() = assertEquals(PauseCheck.NO_VALUE, checkPause(null, 125_000.0, 9_000))
}
