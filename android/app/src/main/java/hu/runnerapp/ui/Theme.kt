package hu.runnerapp.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val Light = lightColorScheme(
    primary = Color(0xFF0B6B62), onPrimary = Color.White, primaryContainer = Color(0xFFA6F2E6), onPrimaryContainer = Color(0xFF00201C),
    secondary = Color(0xFF4A635F), onSecondary = Color.White, secondaryContainer = Color(0xFFCCE8E2), onSecondaryContainer = Color(0xFF06201C),
    tertiary = Color(0xFF8A5100), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFDDB8), onTertiaryContainer = Color(0xFF2C1600),
    background = Color(0xFFF5FBF8), onBackground = Color(0xFF171D1B), surface = Color(0xFFF5FBF8), onSurface = Color(0xFF171D1B), surfaceVariant = Color(0xFFDAE5E1), onSurfaceVariant = Color(0xFF3F4946),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFEFF5F2), surfaceContainer = Color(0xFFE9EFEC), surfaceContainerHigh = Color(0xFFE3EAE7), surfaceContainerHighest = Color(0xFFDEE4E1),
    outline = Color(0xFF6F7976), outlineVariant = Color(0xFFBEC9C5),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF8AD6CA), onPrimary = Color(0xFF003731), primaryContainer = Color(0xFF005048), onPrimaryContainer = Color(0xFFA6F2E6),
    secondary = Color(0xFFB1CCC6), onSecondary = Color(0xFF1C3531), secondaryContainer = Color(0xFF334B47), onSecondaryContainer = Color(0xFFCCE8E2),
    tertiary = Color(0xFFFFB961), onTertiary = Color(0xFF4A2800), tertiaryContainer = Color(0xFF693C00), onTertiaryContainer = Color(0xFFFFDDB8),
    background = Color(0xFF0E1513), onBackground = Color(0xFFDEE4E1), surface = Color(0xFF0E1513), onSurface = Color(0xFFDEE4E1), surfaceVariant = Color(0xFF3F4946), onSurfaceVariant = Color(0xFFBEC9C5),
    surfaceContainerLowest = Color(0xFF090F0E), surfaceContainerLow = Color(0xFF171D1B), surfaceContainer = Color(0xFF1B211F), surfaceContainerHigh = Color(0xFF252B2A), surfaceContainerHighest = Color(0xFF303634),
    outline = Color(0xFF899390), outlineVariant = Color(0xFF3F4946),
)

/** Adatszínek: háttérképtől függetlenek, hogy egy szín mindig ugyanazt jelentse (színtévesztőkre ellenőrzött sorrend). */
@Immutable
class DataColors(dark: Boolean) {
    val blue = Color(if (dark) 0xFF338CED else 0xFF257DE0)
    val orange = Color(if (dark) 0xFFE76624 else 0xFFF47230)
    val aqua = Color(if (dark) 0xFF00A888 else 0xFF00B894)
    val yellow = Color(if (dark) 0xFFD28E05 else 0xFFF2A600)
    val magenta = Color(if (dark) 0xFFE24D8B else 0xFFEE7FAC)
    val red = Color(if (dark) 0xFFEB6263 else 0xFFEC4647)
    val pace get() = blue
    val hr get() = red
    val cadence get() = aqua
    val zones = listOf(blue, aqua, yellow, orange, red)
    val macros = listOf(blue, orange, aqua) // fehérje, szénhidrát, zsír
    val good = Color(0xFF0AAC23)
    val warn = Color(0xFFFBB315)
    val alert = Color(0xFFDC3C3D)
    /** Egyszínű skála halványtól erősig. */
    val ramp = if (dark) listOf(Color(0xFF0E3D7E), Color(0xFF1757AC), Color(0xFF2370CD), Color(0xFF519CED), Color(0xFF9DC8F7)) else listOf(Color(0xFFCCE3FD), Color(0xFF84B9F3), Color(0xFF338CED), Color(0xFF1B64BE), Color(0xFF0E3D7E))
}

val LocalData = staticCompositionLocalOf { DataColors(false) }

private val base = Typography()
private val Type = Typography(
    displayMedium = base.displayMedium.copy(fontWeight = FontWeight.Bold), displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Bold),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold), headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold), titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
)

@Composable
fun AppTheme(mode: String = "auto", dynamic: Boolean = true, content: @Composable () -> Unit) {
    val dark = when (mode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val ctx = LocalContext.current
    val scheme = when {
        dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    CompositionLocalProvider(LocalData provides DataColors(dark)) {
        MaterialTheme(scheme, shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp)), typography = Type, content = content)
    }
}
