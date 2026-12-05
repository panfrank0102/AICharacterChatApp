package com.myagent.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.myagent.app.data.prefs.SettingsDataStore
import com.myagent.app.ui.navigation.AICharacterChatNavHost
import com.myagent.app.ui.theme.AICharacterChatAppTheme
import com.myagent.app.ui.theme.resolveDarkTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by SettingsDataStore.settingsFlow.collectAsState(
                initial = SettingsDataStore.AppSettings(),
            )
            val darkTheme = resolveDarkTheme(settings.themeMode)

            LaunchedEffect(darkTheme) {
                val barStyle = if (darkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle,
                )
            }

            AICharacterChatAppTheme(
                darkTheme = darkTheme,
                dynamicColor = settings.dynamicColor,
                chatFontScale = settings.chatFontScale,
            ) {
                AICharacterChatNavHost()
            }
        }
    }
}
