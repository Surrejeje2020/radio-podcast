package com.rossradio.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.rossradio.app.R

/** Ubuntu orange, the one accent of the Yaru look. */
val UbuntuOrange = Color(0xFFE95420)

/** Colours of the Ubuntu look that Material has no slot for. */
@Immutable
data class UbuntuColors(
    /** Orange for text and links: lighter on dark, darker on light, so it stays readable. */
    val accentText: Color,
    /** Track behind the pill toggle and progress bars. */
    val track: Color,
    /** Hairline under the header bar and above the tab bar. */
    val hairline: Color,
    val isDark: Boolean,
)

val LocalUbuntuColors = staticCompositionLocalOf {
    UbuntuColors(Color(0xFFFF8A5C), Color(0xFF1F1F1F), Color(0xFF1F1F1F), true)
}

/** Shortcut: `MaterialTheme.ubuntu.accentText`. */
val MaterialTheme.ubuntu: UbuntuColors
    @Composable get() = LocalUbuntuColors.current

// Dark: the mock's greys. Light: Yaru's light greys with the same orange.
private val DarkColors = darkColorScheme(
    primary = UbuntuOrange,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF5A2A18),
    onPrimaryContainer = Color(0xFFFFDBCF),
    secondary = Color(0xFFFF8A5C),
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF5A3324), // tab pill: orange at ~22 % over the bar
    onSecondaryContainer = Color(0xFFFF8A5C),
    background = Color(0xFF2A2A2A),
    onBackground = Color.White,
    surface = Color(0xFF2A2A2A),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF1F1F1F),
    onSurfaceVariant = Color(0xFFC4C4C4),
    surfaceContainerLowest = Color(0xFF242424),
    surfaceContainerLow = Color(0xFF2E2E2E),
    surfaceContainer = Color(0xFF333333), // header bar, tab bar
    surfaceContainerHigh = Color(0xFF383838), // cards
    surfaceContainerHighest = Color(0xFF3F3F3F), // mini player, menus
    outline = Color(0xFF6E6E6E),
    outlineVariant = Color(0xFF1F1F1F),
    error = Color(0xFFFF7B6B),
    onError = Color.Black,
)

private val LightColors = lightColorScheme(
    primary = UbuntuOrange,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBCF),
    onPrimaryContainer = Color(0xFF5A1A04),
    secondary = Color(0xFFC34113),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFBDACD),
    onSecondaryContainer = Color(0xFFA8370F),
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF3D3D3D),
    surface = Color(0xFFFAFAFA),
    onSurface = Color(0xFF3D3D3D),
    surfaceVariant = Color(0xFFE3E3E3),
    onSurfaceVariant = Color(0xFF666666),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF5F5F5),
    surfaceContainer = Color(0xFFEBEBEB),
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFF2F2F2),
    outline = Color(0xFF9A9A9A),
    outlineVariant = Color(0xFFD6D6D6),
    error = Color(0xFFC01C28),
    onError = Color.White,
)

private val DarkExtra = UbuntuColors(
    accentText = Color(0xFFFF8A5C),
    track = Color(0xFF1F1F1F),
    hairline = Color(0xFF1F1F1F),
    isDark = true,
)

private val LightExtra = UbuntuColors(
    accentText = Color(0xFFC34113),
    track = Color(0xFFE3E3E3),
    hairline = Color(0xFFD6D6D6),
    isDark = false,
)

val Ubuntu = FontFamily(
    Font(R.font.ubuntu_regular, FontWeight.Normal),
    Font(R.font.ubuntu_medium, FontWeight.Medium),
    Font(R.font.ubuntu_bold, FontWeight.Bold),
)

private fun TextStyle.ubuntu(weight: FontWeight? = null) =
    copy(fontFamily = Ubuntu, fontWeight = weight ?: fontWeight)

private val UbuntuTypography = Typography().run {
    copy(
        displayLarge = displayLarge.ubuntu(),
        displayMedium = displayMedium.ubuntu(),
        displaySmall = displaySmall.ubuntu(),
        headlineLarge = headlineLarge.ubuntu(FontWeight.Bold),
        headlineMedium = headlineMedium.ubuntu(FontWeight.Bold),
        headlineSmall = headlineSmall.ubuntu(FontWeight.Bold),
        titleLarge = titleLarge.ubuntu(FontWeight.Bold),
        titleMedium = titleMedium.ubuntu(FontWeight.Bold),
        titleSmall = titleSmall.ubuntu(FontWeight.Bold),
        bodyLarge = bodyLarge.ubuntu(),
        bodyMedium = bodyMedium.ubuntu(),
        bodySmall = bodySmall.ubuntu(),
        labelLarge = labelLarge.ubuntu(FontWeight.Bold),
        labelMedium = labelMedium.ubuntu(FontWeight.Medium),
        labelSmall = labelSmall.ubuntu(FontWeight.Medium),
    )
}

@Composable
fun RossRadioTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    /** Wallpaper colours (Android 12+) instead of RossRadio's orange. */
    dynamic: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val useDynamic = dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val scheme = when {
        useDynamic && darkTheme -> dynamicDarkColorScheme(context)
        useDynamic -> dynamicLightColorScheme(context)
        darkTheme -> DarkColors
        else -> LightColors
    }
    val extra = if (useDynamic) {
        UbuntuColors(
            accentText = scheme.primary,
            track = scheme.surfaceVariant,
            hairline = scheme.outlineVariant,
            isDark = darkTheme,
        )
    } else if (darkTheme) DarkExtra else LightExtra
    CompositionLocalProvider(LocalUbuntuColors provides extra) {
        MaterialTheme(
            colorScheme = scheme,
            typography = UbuntuTypography,
            content = content,
        )
    }
}
