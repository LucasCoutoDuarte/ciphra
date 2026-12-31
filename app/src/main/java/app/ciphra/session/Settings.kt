package app.ciphra.session

import android.content.Context

/** Preferências sem nenhum dado secreto. */
class Settings(context: Context) {
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var lockTimeoutSeconds: Int
        get() = preferences.getInt(LOCK_TIMEOUT, DEFAULT_TIMEOUT_SECONDS)
            .takeIf { it in TIMEOUT_OPTIONS } ?: DEFAULT_TIMEOUT_SECONDS
        set(value) = preferences.edit().putInt(LOCK_TIMEOUT, value).apply()

    companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 60
        val TIMEOUT_OPTIONS = listOf(0, 30, 60, 300)
        private const val LOCK_TIMEOUT = "lock_timeout_seconds"
    }
}
