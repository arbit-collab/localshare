package com.example.localshare.data.session

import android.content.Context

data class SavedConnection(
    val baseUrl: String,
    val token: String,
    val sessionName: String
)

class SessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveSessionName(name: String) {
        prefs.edit().putString(KEY_SESSION_NAME, name.trim()).apply()
    }

    fun getSessionName(): String {
        return prefs.getString(KEY_SESSION_NAME, "").orEmpty().trim()
    }

    fun saveConnection(baseUrl: String, token: String, sessionName: String) {
        prefs.edit()
            .putString(KEY_BASE_URL, baseUrl.trim())
            .putString(KEY_TOKEN, token.trim())
            .putString(KEY_SESSION_NAME, sessionName.trim())
            .apply()
    }

    fun getConnection(): SavedConnection {
        return SavedConnection(
            baseUrl = prefs.getString(KEY_BASE_URL, "").orEmpty().trim(),
            token = prefs.getString(KEY_TOKEN, "").orEmpty().trim(),
            sessionName = prefs.getString(KEY_SESSION_NAME, "").orEmpty().trim()
        )
    }

    fun saveThemeMode(mode: AppThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
    }

    fun getThemeMode(): AppThemeMode {
        val raw = prefs.getString(KEY_THEME_MODE, AppThemeMode.SYSTEM.name).orEmpty()
        return runCatching { AppThemeMode.valueOf(raw) }.getOrDefault(AppThemeMode.SYSTEM)
    }

    fun clearSession() {
        prefs.edit()
            .remove(KEY_BASE_URL)
            .remove(KEY_TOKEN)
            .remove(KEY_SESSION_NAME)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "localshare_session"
        private const val KEY_SESSION_NAME = "session_name"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_TOKEN = "pair_token"
        private const val KEY_THEME_MODE = "theme_mode"
    }
}
