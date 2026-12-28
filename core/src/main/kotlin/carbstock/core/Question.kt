package carbstock.core

/** Keys in the first moment after the question opens are ignored: they were meant for the ride page. */
const val KEY_GUARD_MS = 1_000L
const val ANSWER_WITHIN_MS = 10_000L
private const val STANDING_BELOW_MPS = 1.0
private const val TURN_WITHIN_M = 200.0

enum class Answer { YES, NO, NONE }

/** The four hardware keys by corner; [code] is the Android key code they arrive with. */
enum class Key(val code: Int) {
    MINUS(260), PLUS(261), NO(4), YES(262);

    companion object {
        fun of(code: Int): Key? = entries.firstOrNull { it.code == code }
    }
}

/** One drink question: how many sips, and what was answered. */
class DrinkQuestion(private val openedAtMs: Long, sips: Int) {
    var sips = sips
        private set
    var answer: Answer? = null
        private set

    /** False when the key or tap has no effect. */
    fun press(key: Key, nowMs: Long): Boolean {
        if (answer != null || nowMs - openedAtMs < KEY_GUARD_MS || expire(nowMs)) return false
        when (key) {
            Key.MINUS -> sips = maxOf(1, sips - 1)
            Key.PLUS -> sips++
            Key.NO -> answer = Answer.NO
            Key.YES -> answer = Answer.YES
        }
        return true
    }

    /** True when this call ran the time out; the item then stays open, it is not a "no". */
    fun expire(nowMs: Long): Boolean {
        if (answer != null || nowMs - openedAtMs < ANSWER_WITHIN_MS) return false
        answer = Answer.NONE
        return true
    }
}

enum class Held { STANDING, TURN_AHEAD }

/** Why the question must not open by itself now; null = it may. Unknown values do not hold it back. */
fun heldBack(speedMps: Double?, distanceToTurnM: Double?): Held? = when {
    speedMps != null && speedMps < STANDING_BELOW_MPS -> Held.STANDING
    distanceToTurnM != null && distanceToTurnM < TURN_WITHIN_M -> Held.TURN_AHEAD
    else -> null
}
