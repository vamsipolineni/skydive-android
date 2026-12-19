package com.skydive.agent.agent

import android.content.Context
import android.content.Intent
import com.skydive.agent.accessibility.SkydiveAccessibilityService
import com.skydive.agent.data.SecurePrefs
import kotlinx.coroutines.delay

interface AgentCallbacks {
    fun onStatus(message: String)
    fun onHighlightTap(x: Float, y: Float)
    fun onHighlightSwipe(x1: Float, y1: Float, x2: Float, y2: Float)
    suspend fun onConfirmRisky(reason: String, actionSummary: String): Boolean
    fun onAskUser(question: String)
    fun onDone(summary: String)
    fun onError(message: String)
}

class AgentLoop(
    private val context: Context,
    private val prefs: SecurePrefs,
    private val gemini: GeminiClient = GeminiClient()
) {
    @Volatile
    private var cancelled = false

    fun stop() {
        cancelled = true
    }

    suspend fun run(goal: String, callbacks: AgentCallbacks) {
        cancelled = false
        val apiKey = prefs.geminiApiKey
        if (apiKey.isBlank()) {
            callbacks.onError("Add your Gemini API key in the PoVa Dive app first.")
            return
        }

        val service = SkydiveAccessibilityService.instance
        if (service == null) {
            callbacks.onError("Enable PoVa Dive Screen Control in Accessibility settings.")
            return
        }

        val history = mutableListOf<String>()
        val maxSteps = prefs.maxSteps
        val model = prefs.modelName

        for (step in 1..maxSteps) {
            if (cancelled) {
                callbacks.onStatus("Stopped.")
                return
            }

            callbacks.onStatus("Step $step/$maxSteps: reading screen…")
            val (w, h) = service.getScreenMetrics()
            val uiTree = service.dumpUiTree()
            val screenshot = service.captureScreenshotBase64()

            if (cancelled) return

            callbacks.onStatus("Step $step/$maxSteps: thinking…")
            val result = gemini.nextAction(
                apiKey = apiKey,
                model = model,
                goal = goal,
                uiTree = uiTree,
                screenshotBase64 = screenshot,
                history = history,
                screenWidth = w,
                screenHeight = h
            )

            val action = result.getOrElse { err ->
                callbacks.onError(err.message ?: "Gemini request failed")
                return
            }

            if (cancelled) return

            if (prefs.requireConfirmOnRisky && action.risky) {
                val summary = describe(action)
                val reason = action.confirmReason ?: "This action may have side effects."
                val approved = callbacks.onConfirmRisky(reason, summary)
                if (!approved || cancelled) {
                    callbacks.onStatus("Cancelled before risky action.")
                    return
                }
            }

            when (action) {
                is AgentAction.Tap -> {
                    callbacks.onStatus("Tapping (${action.x.toInt()}, ${action.y.toInt()}) — ${action.thought}")
                    callbacks.onHighlightTap(action.x, action.y)
                    delay(280)
                    val ok = service.tap(action.x, action.y)
                    history.add("tap(${action.x.toInt()},${action.y.toInt()}) ok=$ok (${action.thought})")
                    delay(900)
                }

                is AgentAction.Swipe -> {
                    callbacks.onStatus("Swiping — ${action.thought}")
                    callbacks.onHighlightSwipe(action.x1, action.y1, action.x2, action.y2)
                    delay(220)
                    val ok = service.swipe(action.x1, action.y1, action.x2, action.y2, action.durationMs)
                    history.add("swipe ok=$ok (${action.thought})")
                    delay(900)
                }

                is AgentAction.TypeText -> {
                    callbacks.onStatus("Typing \"${action.text.take(24)}\"")
                    val ok = service.typeText(action.text)
                    history.add("type(\"${action.text.take(30)}\") ok=$ok (${action.thought})")
                    delay(700)
                }

                is AgentAction.OpenApp -> {
                    callbacks.onStatus("Opening ${action.appName}…")
                    val ok = launchAppByName(action.appName)
                    history.add("open_app(\"${action.appName}\") ok=$ok")
                    delay(1400)
                }

                is AgentAction.Back -> {
                    callbacks.onStatus("Going back")
                    service.pressBack()
                    history.add("back (${action.thought})")
                    delay(800)
                }

                is AgentAction.Home -> {
                    callbacks.onStatus("Going home")
                    service.pressHome()
                    history.add("home (${action.thought})")
                    delay(900)
                }

                is AgentAction.Wait -> {
                    callbacks.onStatus("Waiting… ${action.thought}")
                    delay(action.ms)
                    history.add("wait(${action.ms}ms)")
                }

                is AgentAction.AskUser -> {
                    callbacks.onAskUser(action.question)
                    return
                }

                is AgentAction.Done -> {
                    callbacks.onDone(action.summary)
                    return
                }
            }
        }

        callbacks.onStatus("Reached max steps ($maxSteps). Say another instruction to continue.")
    }

    private fun describe(action: AgentAction): String = when (action) {
        is AgentAction.Tap -> "Tap at (${action.x.toInt()}, ${action.y.toInt()}) — ${action.thought}"
        is AgentAction.Swipe -> "Swipe — ${action.thought}"
        is AgentAction.TypeText -> "Type \"${action.text.take(40)}\""
        is AgentAction.OpenApp -> "Open app \"${action.appName}\""
        is AgentAction.Back -> "Press Back"
        is AgentAction.Home -> "Press Home"
        is AgentAction.Wait -> "Wait ${action.ms}ms"
        is AgentAction.AskUser -> action.question
        is AgentAction.Done -> action.summary
    }

    private fun launchAppByName(target: String): Boolean {
        val normalized = target.trim().lowercase()
        if (normalized.isEmpty()) return false

        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, 0)

        val match = apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase() == normalized
        } ?: apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase().contains(normalized) ||
                it.activityInfo.packageName.lowercase().contains(normalized)
        } ?: return false

        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return true
    }
}
