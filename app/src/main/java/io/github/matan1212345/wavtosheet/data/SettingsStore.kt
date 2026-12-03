package io.github.matan1212345.wavtosheet.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Settings in SharedPreferences, exposed as a flow (the simplest storage that works). */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<Settings> = _state.asStateFlow()

    fun update(transform: (Settings) -> Settings) {
        val next = synchronized(this) {
            val s = transform(_state.value)
            _state.value = s
            s
        }
        prefs.edit()
            .putString("themeMode", next.themeMode.name)
            .putBoolean("pureBlack", next.pureBlack)
            .putBoolean("dynamicColor", next.dynamicColor)
            .putInt("accent", next.accent)
            .putBoolean("animations", next.animations)
            .putBoolean("fastProcessing", next.fastProcessing)
            .putBoolean("keepStems", next.keepStems)
            .apply()
    }

    private fun read(): Settings {
        val d = Settings()
        return Settings(
            themeMode = runCatching { ThemeMode.valueOf(prefs.getString("themeMode", null) ?: "") }.getOrDefault(d.themeMode),
            pureBlack = prefs.getBoolean("pureBlack", d.pureBlack),
            dynamicColor = prefs.getBoolean("dynamicColor", d.dynamicColor),
            accent = prefs.getInt("accent", d.accent),
            animations = prefs.getBoolean("animations", d.animations),
            fastProcessing = prefs.getBoolean("fastProcessing", d.fastProcessing),
            keepStems = prefs.getBoolean("keepStems", d.keepStems),
        )
    }
}
