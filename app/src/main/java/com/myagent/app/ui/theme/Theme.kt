package com.myagent.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.myagent.app.data.prefs.SettingsDataStore

/** 聊天页专属语义色，补充 Material 3 标准角色，保证暖纸浅色与炭蓝夜读的精致层次。 */
@Immutable
data class ChatPalette(
    val aiCardContainer: Color,
    val aiCardBorder: Color,
    val userBubbleContainer: Color,
    val userBubbleContent: Color,
    val actionItalicText: Color,
    val quoteBar: Color,
    val quoteBackground: Color,
    val inlineCodeBackground: Color,
    val statusPanelContainer: Color,
    val statusPanelHeader: Color,
    val statusPanelBorder: Color,
    val statusPanelAccent: Color,
    val summaryContainer: Color,
    val summaryContent: Color,
    val branchOptionContainer: Color,
    val branchOptionBorder: Color,
    val branchBadgeContainer: Color,
    val branchBadgeContent: Color,
    val progressTrack: Color,
    val progressHigh: Color,
    val progressMid: Color,
    val progressLow: Color,
)

private val LightColorScheme = lightColorScheme(
    primary = PaperPrimary,
    onPrimary = PaperOnPrimary,
    primaryContainer = PaperPrimaryContainer,
    onPrimaryContainer = PaperOnPrimaryContainer,
    secondary = PaperSecondary,
    onSecondary = PaperOnSecondary,
    secondaryContainer = PaperSecondaryContainer,
    onSecondaryContainer = PaperOnSecondaryContainer,
    tertiary = PaperTertiary,
    onTertiary = PaperOnTertiary,
    tertiaryContainer = PaperTertiaryContainer,
    onTertiaryContainer = PaperOnTertiaryContainer,
    background = PaperBackground,
    onBackground = PaperOnSurface,
    surface = PaperSurface,
    onSurface = PaperOnSurface,
    surfaceVariant = PaperSurfaceContainer,
    onSurfaceVariant = PaperOnSurfaceVariant,
    surfaceContainerLowest = PaperSurfaceLowest,
    surfaceContainerLow = PaperSurfaceLow,
    surfaceContainer = PaperSurfaceContainer,
    surfaceContainerHigh = PaperSurfaceHigh,
    surfaceContainerHighest = PaperSurfaceHighest,
    outline = PaperOutline,
    outlineVariant = PaperOutlineVariant,
    error = PaperError,
    onError = PaperOnError,
    errorContainer = PaperErrorContainer,
    onErrorContainer = PaperOnErrorContainer,
)

private val DarkColorScheme = darkColorScheme(
    primary = TavernPrimary,
    onPrimary = TavernOnPrimary,
    primaryContainer = TavernPrimaryContainer,
    onPrimaryContainer = TavernOnPrimaryContainer,
    secondary = TavernSecondary,
    onSecondary = TavernOnSecondary,
    secondaryContainer = TavernSecondaryContainer,
    onSecondaryContainer = TavernOnSecondaryContainer,
    tertiary = TavernTertiary,
    onTertiary = TavernOnTertiary,
    tertiaryContainer = TavernTertiaryContainer,
    onTertiaryContainer = TavernOnTertiaryContainer,
    background = TavernBackground,
    onBackground = TavernOnSurface,
    surface = TavernSurface,
    onSurface = TavernOnSurface,
    surfaceVariant = TavernSurfaceContainer,
    onSurfaceVariant = TavernOnSurfaceVariant,
    surfaceContainerLowest = TavernSurfaceLowest,
    surfaceContainerLow = TavernSurfaceLow,
    surfaceContainer = TavernSurfaceContainer,
    surfaceContainerHigh = TavernSurfaceHigh,
    surfaceContainerHighest = TavernSurfaceHighest,
    outline = TavernOutline,
    outlineVariant = TavernOutlineVariant,
    error = TavernError,
    onError = TavernOnError,
    errorContainer = TavernErrorContainer,
    onErrorContainer = TavernOnErrorContainer,
)

private fun buildChatPalette(colorScheme: ColorScheme, darkTheme: Boolean, dynamicColor: Boolean): ChatPalette {
    if (!dynamicColor) {
        return if (darkTheme) {
            ChatPalette(
                aiCardContainer = TavernSurfaceLow,
                aiCardBorder = TavernOutlineVariant,
                userBubbleContainer = TavernPrimaryContainer,
                userBubbleContent = TavernOnPrimaryContainer,
                actionItalicText = Color(0xFFB1B7C4),
                quoteBar = TavernPrimary,
                quoteBackground = Color(0xFF151922),
                inlineCodeBackground = TavernSurfaceHigh,
                statusPanelContainer = Color(0xFF141820),
                statusPanelHeader = Color(0xFF1D232E),
                statusPanelBorder = Color(0xFF2E3646),
                statusPanelAccent = TavernPrimary,
                summaryContainer = Color(0xFF212631),
                summaryContent = Color(0xFFD5CFC4),
                branchOptionContainer = Color(0xFF1F2531),
                branchOptionBorder = Color(0xFF333C4D),
                branchBadgeContainer = TavernTertiaryContainer,
                branchBadgeContent = TavernOnTertiaryContainer,
                progressTrack = Color(0xFF2A3140),
                progressHigh = ProgressHighDark,
                progressMid = ProgressMidDark,
                progressLow = ProgressLowDark,
            )
        } else {
            ChatPalette(
                aiCardContainer = PaperSurfaceLowest,
                aiCardBorder = PaperOutlineVariant,
                userBubbleContainer = PaperPrimaryContainer,
                userBubbleContent = PaperOnPrimaryContainer,
                actionItalicText = Color(0xFF6B6258),
                quoteBar = PaperPrimary,
                quoteBackground = PaperSurfaceLow,
                inlineCodeBackground = PaperSurfaceContainer,
                statusPanelContainer = PaperSurfaceLow,
                statusPanelHeader = PaperSurfaceContainer,
                statusPanelBorder = PaperOutlineVariant,
                statusPanelAccent = PaperTertiary,
                summaryContainer = PaperSecondaryContainer,
                summaryContent = PaperOnSecondaryContainer,
                branchOptionContainer = PaperSurfaceLow,
                branchOptionBorder = PaperOutlineVariant,
                branchBadgeContainer = PaperTertiaryContainer,
                branchBadgeContent = PaperOnTertiaryContainer,
                progressTrack = PaperSurfaceHigh,
                progressHigh = ProgressHighLight,
                progressMid = ProgressMidLight,
                progressLow = ProgressLowLight,
            )
        }
    }
    return ChatPalette(
        aiCardContainer = colorScheme.surfaceContainerLow,
        aiCardBorder = colorScheme.outlineVariant,
        userBubbleContainer = colorScheme.primaryContainer,
        userBubbleContent = colorScheme.onPrimaryContainer,
        actionItalicText = colorScheme.onSurfaceVariant,
        quoteBar = colorScheme.primary,
        quoteBackground = colorScheme.surfaceContainer,
        inlineCodeBackground = colorScheme.surfaceContainerHigh,
        statusPanelContainer = colorScheme.surface,
        statusPanelHeader = colorScheme.surfaceContainer,
        statusPanelBorder = colorScheme.outlineVariant,
        statusPanelAccent = colorScheme.primary,
        summaryContainer = colorScheme.secondaryContainer,
        summaryContent = colorScheme.onSecondaryContainer,
        branchOptionContainer = colorScheme.surfaceContainer,
        branchOptionBorder = colorScheme.outlineVariant,
        branchBadgeContainer = colorScheme.tertiaryContainer,
        branchBadgeContent = colorScheme.onTertiaryContainer,
        progressTrack = colorScheme.surfaceContainerHighest,
        progressHigh = if (darkTheme) ProgressHighDark else ProgressHighLight,
        progressMid = if (darkTheme) ProgressMidDark else ProgressMidLight,
        progressLow = if (darkTheme) ProgressLowDark else ProgressLowLight,
    )
}

/** 聊天页专属语义色表。 */
val LocalChatPalette = compositionLocalOf {
    buildChatPalette(LightColorScheme, darkTheme = false, dynamicColor = false)
}

/** 聊天正文字号缩放倍率（默认 1.0f）。 */
val LocalChatFontScale = compositionLocalOf { 1.0f }

/** 根据主题模式与系统深浅色计算最终是否为深色主题。 */
@Composable
fun resolveDarkTheme(themeMode: SettingsDataStore.ThemeMode): Boolean = when (themeMode) {
    SettingsDataStore.ThemeMode.SYSTEM -> isSystemInDarkTheme()
    SettingsDataStore.ThemeMode.LIGHT -> false
    SettingsDataStore.ThemeMode.DARK -> true
}

@Composable
fun AICharacterChatAppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    chatFontScale: Float = 1.0f,
    content: @Composable () -> Unit,
) {
    val useDynamic = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val colorScheme = when {
        useDynamic -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    val chatPalette = buildChatPalette(
        colorScheme = colorScheme,
        darkTheme = darkTheme,
        dynamicColor = useDynamic,
    )

    CompositionLocalProvider(
        LocalChatPalette provides chatPalette,
        LocalChatFontScale provides chatFontScale,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content,
        )
    }
}
