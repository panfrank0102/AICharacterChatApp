package com.myagent.app.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** 全局设置的数据存储文件（settings.preferences_pb）。 */
private val Context.dataStore by preferencesDataStore(name = "settings")

/**
 * 全局设置（DataStore Preferences）。
 *
 * 需在 Application 中调用 [init] 完成初始化，之后通过 [settingsFlow] 观察、通过 set 系列方法修改。
 */
object SettingsDataStore {

    private lateinit var appContext: Context

    private val globalPromptKey = stringPreferencesKey("global_prompt")
    private val contextLimitCharsKey = intPreferencesKey("context_limit_chars")
    private val temperatureKey = floatPreferencesKey("temperature")
    private val defaultPresetIdKey = longPreferencesKey("default_preset_id")
    private val themeModeKey = stringPreferencesKey("theme_mode")
    private val dynamicColorKey = booleanPreferencesKey("dynamic_color")
    private val chatFontScaleKey = floatPreferencesKey("chat_font_scale")

    /** 应用主题模式。 */
    enum class ThemeMode(val storageKey: String, val label: String) {
        SYSTEM("system", "跟随系统"),
        LIGHT("light", "暖纸浅色"),
        DARK("dark", "炭蓝夜读"),
        ;

        companion object {
            fun fromKey(raw: String?): ThemeMode =
                entries.firstOrNull { it.storageKey == raw } ?: SYSTEM
        }
    }

    /** 聊天正文字号缩放可选档位。 */
    val CHAT_FONT_SCALE_OPTIONS: List<Pair<Float, String>> = listOf(
        0.90f to "小",
        1.00f to "标准",
        1.12f to "大",
        1.25f to "特大",
    )

    /** 全局设置的快照。 */
    data class AppSettings(
        val globalPrompt: String = "",
        val contextLimitChars: Int = 100_000,
        val temperature: Float = 0.7f,
        val defaultPresetId: Long? = null,
        val themeMode: ThemeMode = ThemeMode.SYSTEM,
        val dynamicColor: Boolean = false,
        val chatFontScale: Float = 1.0f,
    )

    /** 使用 Application Context 完成初始化（幂等）。 */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** 全局设置的数据流；未设置的键返回默认值。 */
    val settingsFlow: Flow<AppSettings>
        get() = appContext.dataStore.data.map { prefs ->
            AppSettings(
                globalPrompt = prefs[globalPromptKey] ?: "",
                contextLimitChars = prefs[contextLimitCharsKey] ?: 100_000,
                temperature = prefs[temperatureKey] ?: 0.7f,
                defaultPresetId = prefs[defaultPresetIdKey]?.takeIf { it != -1L },
                themeMode = ThemeMode.fromKey(prefs[themeModeKey]),
                dynamicColor = prefs[dynamicColorKey] ?: false,
                chatFontScale = (prefs[chatFontScaleKey] ?: 1.0f).coerceIn(0.85f, 1.35f),
            )
        }

    suspend fun setGlobalPrompt(value: String) {
        appContext.dataStore.edit { prefs ->
            prefs[globalPromptKey] = value
        }
    }

    suspend fun setContextLimitChars(value: Int) {
        appContext.dataStore.edit { prefs ->
            prefs[contextLimitCharsKey] = value
        }
    }

    suspend fun setTemperature(value: Float) {
        appContext.dataStore.edit { prefs ->
            prefs[temperatureKey] = value
        }
    }

    suspend fun setDefaultPresetId(value: Long?) {
        appContext.dataStore.edit { prefs ->
            prefs[defaultPresetIdKey] = value ?: -1L
        }
    }

    suspend fun setThemeMode(value: ThemeMode) {
        appContext.dataStore.edit { prefs ->
            prefs[themeModeKey] = value.storageKey
        }
    }

    suspend fun setDynamicColor(value: Boolean) {
        appContext.dataStore.edit { prefs ->
            prefs[dynamicColorKey] = value
        }
    }

    suspend fun setChatFontScale(value: Float) {
        appContext.dataStore.edit { prefs ->
            prefs[chatFontScaleKey] = value.coerceIn(0.85f, 1.35f)
        }
    }
}
