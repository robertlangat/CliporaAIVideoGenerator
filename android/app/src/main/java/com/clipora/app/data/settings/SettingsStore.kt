package com.clipora.app.data.settings

import android.content.Context
import com.clipora.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class AppSettings(
    val demoMode: Boolean,
    val apiBaseUrl: String,
    val notificationsEnabled: Boolean,
)

/** Small key-value settings. The auth token lives here too; it is a device-scoped bearer token. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("clipora_settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun read() = AppSettings(
        demoMode = prefs.getBoolean(KEY_DEMO, BuildConfig.DEFAULT_DEMO_MODE),
        apiBaseUrl = prefs.getString(KEY_URL, BuildConfig.DEFAULT_API_BASE_URL)!!,
        notificationsEnabled = prefs.getBoolean(KEY_NOTIFY, false),
    )

    fun setDemoMode(enabled: Boolean) = edit { putBoolean(KEY_DEMO, enabled) }
    fun setApiBaseUrl(url: String) = edit { putString(KEY_URL, url.trim().trimEnd('/')); remove(KEY_TOKEN) }
    fun setNotificationsEnabled(enabled: Boolean) = edit { putBoolean(KEY_NOTIFY, enabled) }

    val deviceId: String
        get() = prefs.getString(KEY_DEVICE, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_DEVICE, it).apply()
        }

    var authToken: String?
        get() = prefs.getString(KEY_TOKEN, null)
        set(value) { prefs.edit().putString(KEY_TOKEN, value).apply() }

    private inline fun edit(block: android.content.SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(block).apply()
        _settings.value = read()
    }

    private companion object {
        const val KEY_DEMO = "demo_mode"
        const val KEY_URL = "api_base_url"
        const val KEY_NOTIFY = "notifications"
        const val KEY_DEVICE = "device_id"
        const val KEY_TOKEN = "auth_token"
    }
}
