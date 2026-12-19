package com.skydive.agent.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class SecurePrefs(context: Context) {
    private val prefs = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "skydive_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        context.getSharedPreferences("skydive_fallback_prefs", Context.MODE_PRIVATE)
    }

    var geminiApiKey: String
        get() = prefs.getString(KEY_GEMINI_API, "") ?: ""
        set(value) = prefs.edit().putString(KEY_GEMINI_API, value.trim()).apply()

    var modelName: String
        get() = prefs.getString(KEY_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(value) = prefs.edit().putString(KEY_MODEL, value.trim().ifEmpty { DEFAULT_MODEL }).apply()

    var maxSteps: Int
        get() = prefs.getInt(KEY_MAX_STEPS, 15).coerceIn(1, 40)
        set(value) = prefs.edit().putInt(KEY_MAX_STEPS, value.coerceIn(1, 40)).apply()

    var requireConfirmOnRisky: Boolean
        get() = prefs.getBoolean(KEY_CONFIRM_RISKY, true)
        set(value) = prefs.edit().putBoolean(KEY_CONFIRM_RISKY, value).apply()

    companion object {
        private const val KEY_GEMINI_API = "gemini_api_key"
        private const val KEY_MODEL = "gemini_model"
        private const val KEY_MAX_STEPS = "max_steps"
        private const val KEY_CONFIRM_RISKY = "confirm_risky"
        const val DEFAULT_MODEL = "gemini-2.5-flash"
    }
}
