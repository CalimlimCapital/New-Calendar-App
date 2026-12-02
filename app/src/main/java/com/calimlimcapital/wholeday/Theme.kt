package com.calimlimcapital.wholeday

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/** Light, dark, or follow the phone's setting. Saved in settings as its name. */
enum class ThemeMode(val label: String) { SYSTEM("Match phone"), LIGHT("Light"), DARK("Dark") }

/** Open Sans, bundled with the app (SIL Open Font License; see FONT-LICENSE-OFL.txt). */
val OpenSans = FontFamily(
    Font(R.font.open_sans_regular, FontWeight.Normal),
    Font(R.font.open_sans_semibold, FontWeight.SemiBold),
    Font(R.font.open_sans_bold, FontWeight.Bold),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1D4ED8),
    onPrimary = Color.White,
    background = Color(0xFFF8FAFC),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurface = Color(0xFF0F172A),
    onSurfaceVariant = Color(0xFF475569),
    error = Color(0xFFB91C1C),
    errorContainer = Color(0xFFFEF2F2),
    outline = Color(0xFFCBD5E1),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8AB4FF),
    onPrimary = Color(0xFF0B1B3F),
    background = Color(0xFF0B1120),
    surface = Color(0xFF111827),
    surfaceVariant = Color(0xFF1F2937),
    onSurface = Color(0xFFE5E7EB),
    onSurfaceVariant = Color(0xFF9CA3AF),
    error = Color(0xFFF87171),
    errorContainer = Color(0xFF3B1214),
    outline = Color(0xFF374151),
)

private fun TextStyle.inOpenSans() = copy(fontFamily = OpenSans)

private val OpenSansTypography = Typography().let { t ->
    Typography(
        displayLarge = t.displayLarge.inOpenSans(), displayMedium = t.displayMedium.inOpenSans(),
        displaySmall = t.displaySmall.inOpenSans(), headlineLarge = t.headlineLarge.inOpenSans(),
        headlineMedium = t.headlineMedium.inOpenSans(), headlineSmall = t.headlineSmall.inOpenSans(),
        titleLarge = t.titleLarge.inOpenSans(), titleMedium = t.titleMedium.inOpenSans(),
        titleSmall = t.titleSmall.inOpenSans(), bodyLarge = t.bodyLarge.inOpenSans(),
        bodyMedium = t.bodyMedium.inOpenSans(), bodySmall = t.bodySmall.inOpenSans(),
        labelLarge = t.labelLarge.inOpenSans(), labelMedium = t.labelMedium.inOpenSans(),
        labelSmall = t.labelSmall.inOpenSans(),
    )
}

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun WholedayTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = OpenSansTypography,
        content = content,
    )
}

// Shorthand colours used across the screens; they switch with light and dark mode.
val Blue: Color @Composable get() = MaterialTheme.colorScheme.primary
val Red: Color @Composable get() = MaterialTheme.colorScheme.error
val Grey: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
val ClashBackground: Color @Composable get() = MaterialTheme.colorScheme.errorContainer
val SoftBackground: Color @Composable get() = MaterialTheme.colorScheme.surfaceVariant
