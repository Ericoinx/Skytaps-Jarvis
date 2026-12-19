package io.github.himanshujain112.skytaps.control

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import io.github.himanshujain112.skytaps.CommandActivity
import io.github.himanshujain112.skytaps.Provider
import io.github.himanshujain112.skytaps.Skytaps
import io.github.himanshujain112.skytaps.chat.UserNotice
import io.github.himanshujain112.skytaps.live.ListeningService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

class PhoneService : AccessibilityService() {
    companion object {
        private val service = MutableStateFlow<PhoneService?>(null)
        val current = service.asStateFlow()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var task: Job? = null
    private val overlay by lazy { FloatingControls(this) }
    private val planner get() = (application as Skytaps).planner
    private val live get() = ListeningService.active.value
    private var clearMessage: Job? = null
    private val turn = PhoneTurn(SystemClock::elapsedRealtime)
    private val toolLock = Mutex()
    private var review: CompletableDeferred<Boolean>? = null
    private var ignoreOwnEventsUntil = 0L
    private var touched = false
    private var nextUtterance = true
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = dismiss()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        service.value = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.packageName == packageName || event.packageName == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (review != null && event.packageName != reviewPackage) review?.complete(false)
            return
        }
        if (event.eventTime <= ignoreOwnEventsUntil || (!live && task?.isActive != true)) return
        // The user changed the app while we were observing, deciding or waiting for approval.
        if (task?.isActive == true || review != null || toolLock.isLocked || (live && turn.active)) {
            task?.cancel()
            interruptTools()
            touched = true
            result("You have control. ${if (live) "Say another command to continue." else ""}".trim())
        }
    }
    override fun onInterrupt() = dismiss()
    override fun onDestroy() {
        if (service.value === this) {
            service.value = null
            unregisterReceiver(screenOff)
        }
        dismiss()
        scope.cancel()
        super.onDestroy()
    }

    fun dismiss() {
        ListeningService.stop()
        liveEnded(null)
    }

    fun liveEnded(message: String?) {
        interruptTools()
        touched = false
        clearMessage?.cancel()
        task?.cancel()
        task = null
        overlay.hide()
        if (message != null) overlay.result(message, ::dismiss)
    }

    fun preparingLive() {
        task?.cancel()
        task = null
        overlay.busy("Starting live listening…", ::stop)
    }

    fun listening(text: String) {
        if (!live || task?.isActive == true || review != null) return
        clearMessage?.cancel()
        overlay.listening(text.ifBlank { "Listening…" }, ::stop)
    }

    fun cancelAction() {
        interruptTools()
        task?.cancel()
        task = null
        result("Command cancelled.")
    }

    private fun stop() {
        if (live) ListeningService.stop() else showControls()
    }

    private fun result(message: String) {
        if (!live) return overlay.result(message, ::showControls)
        overlay.listening(message, ::stop)
        clearMessage?.cancel()
        clearMessage = scope.launch {
            delay(5500)
            listening("")
        }
    }

    fun showControls() {
        review?.complete(false)
        task?.cancel()
        task = null
        overlay.idle({ compose(true) }, { compose(false) }, ::dismiss)
    }

    private fun compose(voice: Boolean) {
        overlay.hide()
        startActivity(CommandActivity.intent(this, voice))
    }

    fun runCommand(command: String) {
        touched = false
        review?.complete(false)
        clearMessage?.cancel()
        task?.cancel()
        task = scope.launch {
            try {
                overlay.busy(if (live) command else "Preparing command…", ::stop)
                // Wait for the keyboard and our translucent activity to release the other app.
                if (!live) delay(500)
                result(withTimeout(180_000) { execute(command) })
            } catch (_: TimeoutCancellationException) {
                result("Task timed out.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (notice: UserNotice) {
                result(notice.message.orEmpty())
            } catch (_: java.io.IOException) {
                result("Connection lost. Please try again.")
            } catch (_: Exception) {
                result("Couldn't complete this command safely. Try a shorter request.")
            }
        }
    }

    private var reviewPackage: String? = null

    fun interruptTools() {
        turn.end()
        nextUtterance = true
        review?.complete(false)
        review = null
        reviewPackage = null
        clearMessage?.cancel()
        if (live) listening("")
    }

    fun spoken(text: String, final: Boolean) {
        if (!live || text.isBlank()) return
        if (nextUtterance) {
            turn.begin()
            touched = false
            nextUtterance = false
        }
        if (final) nextUtterance = true
        listening(text.takeLast(260))
    }

    fun answer(text: String) {
        if (live && !touched && !toolLock.isLocked && review == null && text.isNotBlank())
            listening(text.trim().takeLast(500))
    }

    suspend fun tool(arguments: JSONObject): String {
        // A fast tool call can arrive just before the corresponding input transcript.
        // It must still have a spoken turn before receiving any controls.
        if (!turn.active && !touched && arguments.optString("action") == "observe") {
            withTimeoutOrNull(1500) { while (!turn.active && live && !touched) delay(50) }
        }
        val epoch = turn.epoch
        return toolLock.withLock {
            try {
                turn.check(epoch)
                val screen = readScreen().view
                if (arguments.optString("action") == "observe") return@withLock turn.observe(screen, epoch)
                val step = turn.consume(arguments, screen)
                val after = withTimeoutOrNull(75_000) {
                    act(screen, step) { turn.check(epoch) }
                } ?: throw UserNotice("Approval timed out.")
                val result = turn.observe(after, epoch)
                listening("Listening…")
                result
            } catch (cancelled: CancellationException) {
                if (live && epoch == turn.epoch) interruptTools()
                throw cancelled
            } catch (e: Exception) {
                val reason = (e as? UserNotice)?.message ?: "Couldn't safely perform that action."
                if (epoch == turn.epoch) {
                    interruptTools()
                    result(reason)
                }
                JSONObject().put("error", reason).put("stopped", true).toString()
            }
        }
    }

    private suspend fun execute(goal: String): String {
        val provider = planner.selected.value
        val local = localCommand(goal)
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked)
            throw UserNotice("Unlock your phone first.")
        when (local?.kind) {
            Kind.OPEN -> if (launch(local.text)) return "Opened ${local.text}."
            Kind.BACK, Kind.HOME, Kind.RECENTS -> {
                navigate(local.kind)
                return "Navigation requested."
            }
            else -> Unit
        }
        if (provider == Provider.LOCAL && local?.kind !in setOf(Kind.TAP, Kind.DOWN, Kind.UP))
            throw noMatch(goal)
        val history = mutableListOf<String>()
        repeat(8) { index ->
            val before = readScreen().view
            val direct = if (index == 0 && local != null) localTarget(local, before) else null
            val step = direct ?: run {
                if (provider == Provider.LOCAL) throw noMatch(goal)
                overlay.busy("Thinking · Step ${index + 1} of 8", ::stop)
                decodeStep(planner.plan(provider, planRequest(goal, before, history)), before)
            }
            currentCoroutineContext().ensureActive()
            if (step.kind == Kind.DONE || step.kind == Kind.STOP) return step.text
            act(before, step) {}
            if (direct != null) return "Done."
            history.add(before.describe(step))
        }
        return "Stopped after eight steps. Check the screen before continuing."
    }

    private suspend fun act(before: Screen, step: Step, checkTurn: () -> Unit): Screen {
        before.validate(step)
        val bounds = before.items.getOrNull(step.target)?.bounds
        when (decide(step, before)) {
            Decision.BLOCK -> throw UserNotice("Please handle credentials and permissions yourself.")
            Decision.REVIEW -> {
                checkScreen(before)
                val pending = CompletableDeferred<Boolean>()
                review = pending
                reviewPackage = before.app
                val name = runCatching {
                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(before.app, 0))
                }.getOrDefault(before.app)
                overlay.review("$name · ${before.describe(step)}", bounds,
                    { pending.complete(true) }, ::stop)
                try {
                    if (!pending.await()) throw UserNotice("That action was cancelled.")
                } finally {
                    if (review === pending) {
                        review = null
                        reviewPackage = null
                    }
                }
            }
            Decision.RUN -> {
                val message = when (step.kind) {
                    Kind.TYPE -> "Entering text…"
                    Kind.DOWN, Kind.UP -> "Scrolling…"
                    Kind.TAP -> "Tapping ${before.items[step.target].label.take(58)}"
                    Kind.OPEN -> "Opening ${step.text}"
                    else -> "Navigating…"
                }
                overlay.busy(message, ::stop, bounds)
                if (bounds != null) delay(175)
            }
        }
        currentCoroutineContext().ensureActive()
        checkTurn()
        val current = checkScreen(before)
        ignoreOwnEventsUntil = SystemClock.uptimeMillis() + 760
        when (step.kind) {
            Kind.HOME, Kind.BACK -> navigate(step.kind)
            Kind.OPEN -> if (!launch(step.text) { checkTurn(); checkScreen(before) })
                throw UserNotice("No unique app named ${step.text}.")
            else -> perform(current.controls[step.target], step)
        }
        overlay.busy("Checking the result…", ::stop)
        delay(440)
        checkTurn()
        var after = readScreen().view
        if (after == before) {
            delay(640)
            checkTurn()
            after = readScreen().view
        }
        if (after == before) throw UserNotice("I couldn't verify a change. Stopped to avoid repeating the action.")
        if (step.kind == Kind.TYPE && after.items.none { it.fieldValue == step.text })
            throw UserNotice("I couldn't verify the new text. Please check it.")
        return after
    }

    private fun noMatch(goal: String) = UserNotice(
        "No local match for “${goal.take(80)}”. Try “Open Clock” or “Tap Alarm”."
    )

    private fun checkScreen(expected: Screen) = readScreen().also {
        if (it.view != expected) throw UserNotice("The screen changed. The pending action was cancelled.")
    }

    private fun navigate(kind: Kind) {
        val action = when (kind) {
            Kind.HOME -> GLOBAL_ACTION_HOME
            Kind.BACK -> GLOBAL_ACTION_BACK
            Kind.RECENTS -> GLOBAL_ACTION_RECENTS
            else -> error("Unsupported navigation")
        }
        if (!performGlobalAction(action)) throw UserNotice("Navigation is unavailable.")
    }

    private fun perform(node: AccessibilityNodeInfo, step: Step) {
        val result = when (step.kind) {
            Kind.TAP -> node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            Kind.DOWN -> node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            Kind.UP -> node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            Kind.TYPE -> node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, step.text)
            })
            else -> false
        }
        if (!result) throw UserNotice("The app declined this action.")
    }

    @Suppress("DEPRECATION")
    private suspend fun launch(name: String, beforeLaunch: () -> Unit = {}): Boolean {
        val activity = withContext(Dispatchers.IO) {
            val filter = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val launchers = packageManager.queryIntentActivities(filter, 0)
                .filter { it.activityInfo.packageName != packageName }
            val exact = launchers.filter { it.loadLabel(packageManager).toString().equals(name, true) }
            val matches = if (exact.isEmpty() && name.startsWith("the ", true)) {
                launchers.filter { it.loadLabel(packageManager).toString().equals(name.drop(4), true) }
            } else exact
            matches.singleOrNull()?.activityInfo
        } ?: return false
        beforeLaunch()
        startActivity(Intent.makeMainActivity(android.content.ComponentName(activity.packageName, activity.name))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}
