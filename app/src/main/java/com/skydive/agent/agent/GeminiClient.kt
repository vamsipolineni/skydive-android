package com.skydive.agent.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class GeminiClient {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun nextAction(
        apiKey: String,
        model: String,
        goal: String,
        uiTree: String,
        screenshotBase64: String?,
        history: List<String>,
        screenWidth: Int,
        screenHeight: Int
    ): Result<AgentAction> = withContext(Dispatchers.IO) {
        try {
            val url =
                "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"

            val systemPrompt = """
                You are PoVa Dive, an Android screen-control AI agent.
                Your job is to complete the user's goal by choosing ONE next action per turn.
                You receive the current UI element tree (with exact pixel centers @(x,y) and screen size ${screenWidth}x${screenHeight}), and optionally a screenshot of the screen.

                Respond with ONLY a single JSON object (no markdown fences) matching one of:
                - {"action":"tap","x":540,"y":1200,"thought":"short reason","risky":false,"confirm_reason":""}
                - {"action":"swipe","x1":540,"y1":1600,"x2":540,"y2":600,"duration_ms":350,"thought":"scroll down"}
                - {"action":"type","text":"hello world","thought":"enter search query"}
                - {"action":"open_app","app_name":"Settings","thought":"open Settings app"}
                - {"action":"back","thought":"go back"}
                - {"action":"home","thought":"go to home screen"}
                - {"action":"wait","ms":1000,"thought":"wait for page load"}
                - {"action":"done","summary":"short result for user","thought":"goal achieved"}
                - {"action":"ask_user","question":"what you need from user","thought":"need clarification"}

                Safety rules:
                - Set "risky": true and explain "confirm_reason" BEFORE tapping Send, Post, Delete, Pay, Buy, Confirm Purchase, Uninstall, or Transfer buttons, or confirming irreversible actions.
                - If you are stuck or on a secure/password screen, use "ask_user".
                - Prefer coordinates directly from the UI tree @(x,y) whenever possible.
            """.trimIndent()

            val userText = buildString {
                append("User goal: ").append(goal).append("\n\n")
                if (history.isNotEmpty()) {
                    append("Recent actions:\n")
                    history.takeLast(8).forEachIndexed { idx, h ->
                        append("${idx + 1}. $h\n")
                    }
                    append("\n")
                }
                append("Current UI tree:\n").append(uiTree)
            }

            val parts = JSONArray().apply {
                put(JSONObject().put("text", userText))
                if (!screenshotBase64.isNullOrBlank()) {
                    put(
                        JSONObject().put(
                            "inline_data",
                            JSONObject()
                                .put("mime_type", "image/jpeg")
                                .put("data", screenshotBase64)
                        )
                    )
                }
            }

            val payload = JSONObject().apply {
                put(
                    "system_instruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                )
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", parts)
                    )
                )
                put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.2)
                        .put("responseMimeType", "application/json")
                )
            }

            val request = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Gemini API ${response.code}: ${extractErrorMessage(body)}")
                    )
                }

                val root = JSONObject(body)
                val candidates = root.optJSONArray("candidates")
                val text = candidates
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    .orEmpty()
                    .trim()

                if (text.isEmpty()) {
                    return@withContext Result.failure(IllegalStateException("Empty response from Gemini"))
                }

                val cleaned = text
                    .removePrefix("```json")
                    .removePrefix("```")
                    .removeSuffix("```")
                    .trim()

                Result.success(AgentAction.fromJson(JSONObject(cleaned)))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun extractErrorMessage(body: String): String {
        return try {
            JSONObject(body).optJSONObject("error")?.optString("message") ?: body.take(200)
        } catch (_: Exception) {
            body.take(200)
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
