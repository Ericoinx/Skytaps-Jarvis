package io.github.himanshujain112.skytaps.control

import io.github.himanshujain112.skytaps.chat.UserNotice
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PhoneTurnTest {
    private var now = 1_000L
    private val turn = PhoneTurn { now }
    private val screen = Screen("test.app", 1, listOf(Item("Alarm", true, false, false, "4 5 7 9", "clock_id")))
    private fun revision() = JSONObject(turn.observe(screen, turn.epoch)).getInt("revision")
    private fun action(id: Int) = JSONObject().put("revision", id).put("action", "tap").put("target", 0)

    @Test fun aModelCannotStartItsOwnTask() {
        assertThrows(UserNotice::class.java) { revision() }
        turn.begin()
        assertThrows(UserNotice::class.java) { turn.consume(action(0), screen) }
    }

    @Test fun controlsExpireOnUseAndOnScreenChanges() {
        turn.begin()
        val first = revision()
        assertEquals(Kind.TAP, turn.consume(action(first), screen).kind)
        assertThrows(UserNotice::class.java) { turn.consume(action(first), screen) }
        val second = revision()
        assertThrows(UserNotice::class.java) { turn.consume(action(second), screen.copy(window = 2)) }
        assertThrows(UserNotice::class.java) { turn.consume(action(second), screen) }
    }

    @Test fun interruptionInvalidatesEvenAnIdenticalScreen() {
        turn.begin()
        val firstTurn = turn.epoch
        val id = revision()
        turn.end()
        turn.begin()
        revision()
        assertThrows(UserNotice::class.java) { turn.check(firstTurn) }
        assertThrows(UserNotice::class.java) { turn.consume(action(id), screen) }
    }

    @Test fun limitsApplyToTimeAndActionCount() {
        turn.begin()
        repeat(8) { turn.consume(action(revision()), screen) }
        assertThrows(UserNotice::class.java) { turn.consume(action(revision()), screen) }
        turn.begin()
        val last = revision()
        now += 180_001
        assertThrows(UserNotice::class.java) { turn.consume(action(last), screen) }
    }
}
