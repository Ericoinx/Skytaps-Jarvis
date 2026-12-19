package io.github.himanshujain112.skytaps.control

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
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
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = dismiss()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        service.value = this
    }

    // The service reads the active window only when the user starts a task.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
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
        if (!live || task?.isActive == true) return
        clearMessage?.cancel()
        overlay.listening(text.ifBlank { "Listening…" }, ::stop)
    }

    fun cancelAction() {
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
        task?.cancel()
        task = null
        overlay.idle({ compose(true) }, { compose(false) }, ::dismiss)
    }

    private fun compose(voice: Boolean) {
        overlay.hide()
        startActivity(CommandActivity.intent(this, voice))
    }

    fun runCommand(command: String) {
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
            before.validate(step)
            if (step.needsReview) {
                checkScreen(before)
                val review = CompletableDeferred<Unit>()
                val name = runCatching {
                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(before.app, 0))
                }.getOrDefault(before.app)
                overlay.review("$name · ${before.describe(step)}", before.items.getOrNull(step.target)?.bounds,
                    { review.complete(Unit) }, ::stop)
                review.await()
            }
            currentCoroutineContext().ensureActive()
            val current = checkScreen(before)
            overlay.busy("Checking the result…", ::stop)
            when (step.kind) {
                Kind.HOME, Kind.BACK -> navigate(step.kind)
                Kind.OPEN -> if (!launch(step.text)) throw UserNotice("No unique app named ${step.text}.")
                else -> perform(current.controls[step.target], step)
            }
            delay(550)
            var after = readScreen().view
            if (after == before) {
                delay(600)
                after = readScreen().view
            }
            if (after == before)
                throw UserNotice("I couldn't verify a change. Stopped to avoid repeating the action.")
            if (step.kind == Kind.TYPE && after.items.none { it.fieldValue == step.text })
                throw UserNotice("I couldn't verify the new text. Please check it.")
            if (direct != null) return "Done."
            history.add(before.describe(step))
        }
        return "Stopped after eight steps. Check the screen before continuing."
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
    private suspend fun launch(name: String): Boolean {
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
        startActivity(Intent.makeMainActivity(android.content.ComponentName(activity.packageName, activity.name))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}
