package io.github.himanshujain112.skytaps.control

import io.github.himanshujain112.skytaps.chat.UserNotice
import org.json.JSONObject

/** Each observation can authorize at most one operation in the current spoken turn. */
internal class PhoneTurn(private val clock: () -> Long) {
    private var revision = 0
    private var snapshot: Screen? = null
    private var expires = 0L
    private var count = 0
    val active get() = expires > clock()
    var epoch = 0
        private set

    fun begin() {
        end()
        expires = clock() + 180_000
    }

    fun end() {
        epoch++
        count = 0
        expires = 0
        snapshot = null
    }

    fun check(expected: Int) {
        if (expected != epoch || expires <= clock())
            throw UserNotice("Task stopped. Wait for a new voice request.")
    }

    fun observe(screen: Screen, expected: Int): String {
        check(expected)
        snapshot = screen
        return screen.observation().put("revision", ++revision).toString()
    }

    fun consume(arguments: JSONObject, screen: Screen): Step {
        check(epoch)
        val last = snapshot
        snapshot = null
        if (last == null || last != screen || arguments.opt("revision") != revision)
            throw UserNotice("This view changed or was already used. Observe again.")
        val step = decodeStep(arguments.toString(), last)
        if (step.kind == Kind.DONE || step.kind == Kind.STOP) throw UserNotice("Unexpected action.")
        if (++count > 8) throw UserNotice("Eight steps reached. Wait for another command.")
        return step
    }
}
