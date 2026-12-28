package carbstock.core

/** A pause has to last this long before a standing ride time means anything. */
private const val PAUSE_AT_LEAST_MS = 8_000L

enum class PauseCheck { STOOD_STILL, RAN_ON, TOO_SHORT, NO_VALUE }

/** Did the ride time stand still in a pause? [atStart] is read shortly after it began, [atEnd] when the ride goes on. */
fun checkPause(atStart: Double?, atEnd: Double?, pausedMs: Long): PauseCheck = when {
    atStart == null || atEnd == null -> PauseCheck.NO_VALUE
    pausedMs < PAUSE_AT_LEAST_MS -> PauseCheck.TOO_SHORT
    atStart == atEnd -> PauseCheck.STOOD_STILL
    else -> PauseCheck.RAN_ON
}
