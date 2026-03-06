package com.example.localshare.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import com.example.localshare.data.session.AppThemeMode

private val LightColors = lightColorScheme(
    primary = WhatsAppPrimary,
    secondary = WhatsAppSecondary,
    tertiary = WhatsAppAccent,
    background = ChatBackground,
    surface = ColorTokens.LightSurface,
    surfaceVariant = ColorTokens.LightSurfaceVariant,
    onSurface = ColorTokens.LightOnSurface,
    onSurfaceVariant = ColorTokens.LightOnSurfaceVariant,
    primaryContainer = ColorTokens.LightPrimaryContainer,
    onPrimaryContainer = ColorTokens.LightOnPrimaryContainer
)

private val DarkColors = darkColorScheme(
    primary = WhatsAppPrimaryDark,
    secondary = WhatsAppSecondary,
    tertiary = WhatsAppAccent,
    background = DarkChatBackground,
    surface = ColorTokens.DarkSurface,
    surfaceVariant = ColorTokens.DarkSurfaceVariant,
    onSurface = ColorTokens.DarkOnSurface,
    onSurfaceVariant = ColorTokens.DarkOnSurfaceVariant,
    primaryContainer = ColorTokens.DarkPrimaryContainer,
    onPrimaryContainer = ColorTokens.DarkOnPrimaryContainer
)

@Composable
fun LocalShareTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }

    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = Typography,
        content = content
    )
}

private object ColorTokens {
    val LightSurface = androidx.compose.ui.graphics.Color(0xFFFFFFFF)
    val LightSurfaceVariant = androidx.compose.ui.graphics.Color(0xFFF2F3F5)
    val LightOnSurface = androidx.compose.ui.graphics.Color(0xFF111B21)
    val LightOnSurfaceVariant = androidx.compose.ui.graphics.Color(0xFF4A5660)
    val LightPrimaryContainer = androidx.compose.ui.graphics.Color(0xFFD6F5DC)
    val LightOnPrimaryContainer = androidx.compose.ui.graphics.Color(0xFF0B2E13)

    val DarkSurface = androidx.compose.ui.graphics.Color(0xFF111B21)
    val DarkSurfaceVariant = androidx.compose.ui.graphics.Color(0xFF1F2C34)
    val DarkOnSurface = androidx.compose.ui.graphics.Color(0xFFE9EDEF)
    val DarkOnSurfaceVariant = androidx.compose.ui.graphics.Color(0xFFB8C1C7)
    val DarkPrimaryContainer = androidx.compose.ui.graphics.Color(0xFF1F6F62)
    val DarkOnPrimaryContainer = androidx.compose.ui.graphics.Color(0xFFE8FFF4)
}
