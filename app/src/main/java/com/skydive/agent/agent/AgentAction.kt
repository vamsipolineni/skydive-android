package com.skydive.agent.agent

import org.json.JSONObject

sealed class AgentAction {
    abstract val thought: String
    abstract val risky: Boolean
    abstract val confirmReason: String?

    data class Tap(
        val x: Float,
        val y: Float,
        override val thought: String,
        override val risky: Boolean = false,
        override val confirmReason: String? = null
    ) : AgentAction()

    data class Swipe(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val durationMs: Long = 350L,
        override val thought: String,
        override val risky: Boolean = false,
        override val confirmReason: String? = null
    ) : AgentAction()

    data class TypeText(
        val text: String,
        override val thought: String,
        override val risky: Boolean = false,
        override val confirmReason: String? = null
    ) : AgentAction()

    data class OpenApp(
        val appName: String,
        override val thought: String,
        override val risky: Boolean = false,
        override val confirmReason: String? = null
    ) : AgentAction()

    data class Back(
        override val thought: String,
        override val risky: Boolean = false,
        override val confirmReason: String? = null
    ) : AgentAction()

    data class Home(
        override val thought: String,
        override val risky: Boolean = false,
        override val confirmReason: String? = null
    ) : AgentAction()

    data class Wait(
        val ms: Long = 1000L,
        override val thought: String,
        override val risky: Boolean = false,
        override val confirmReason: String? = null
    ) : AgentAction()

    data class Done(
        val summary: String,
        override val thought: String,
        override val risky: Boolean = false,
        override val confirmReason: String? = null
    ) : AgentAction()

    data class AskUser(
        val question: String,
        override val thought: String,
        override val risky: Boolean = false,
        override val confirmReason: String? = null
    ) : AgentAction()

    companion object {
        fun fromJson(json: JSONObject): AgentAction {
            val action = json.optString("action", "ask_user").lowercase()
            val thought = json.optString("thought", "")
            val risky = json.optBoolean("risky", false)
            val confirmReason = json.optString("confirm_reason", "").ifBlank { null }

            return when (action) {
                "tap" -> Tap(
                    x = json.optDouble("x", 0.0).toFloat(),
                    y = json.optDouble("y", 0.0).toFloat(),
                    thought = thought,
                    risky = risky,
                    confirmReason = confirmReason
                )
                "swipe" -> Swipe(
                    x1 = json.optDouble("x1", 500.0).toFloat(),
                    y1 = json.optDouble("y1", 1500.0).toFloat(),
                    x2 = json.optDouble("x2", 500.0).toFloat(),
                    y2 = json.optDouble("y2", 500.0).toFloat(),
                    durationMs = json.optLong("duration_ms", 350L),
                    thought = thought,
                    risky = risky,
                    confirmReason = confirmReason
                )
                "type" -> TypeText(
                    text = json.optString("text", ""),
                    thought = thought,
                    risky = risky,
                    confirmReason = confirmReason
                )
                "open_app" -> OpenApp(
                    appName = json.optString("app_name", ""),
                    thought = thought,
                    risky = risky,
                    confirmReason = confirmReason
                )
                "back" -> Back(thought = thought)
                "home" -> Home(thought = thought)
                "wait" -> Wait(
                    ms = json.optLong("ms", 1000L).coerceIn(200L, 4000L),
                    thought = thought
                )
                "done" -> Done(
                    summary = json.optString("summary", thought.ifBlank { "Task completed." }),
                    thought = thought
                )
                else -> AskUser(
                    question = json.optString("question", thought.ifBlank { "I need your input to continue." }),
                    thought = thought
                )
            }
        }
    }
}
