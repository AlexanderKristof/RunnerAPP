package hu.runnerapp.ui

import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import hu.runnerapp.core.*

/** Egy színvilág a közös themes.json-ból; a PC is ezt használja. */
class Preset(val code: String, val name: String, private val o: Obj) {
    fun color(dark: Boolean, k: String) = Color(0xFF000000 or o.o(if (dark) "dark" else "light")!!.s(k)!!.drop(1).toLong(16))
}

val PRESETS: List<Preset> by lazy { Conf.themes().map { Preset(it.s("code")!!, it.s("name")!!, it) } }

/** A gombok és a kijelölések színei: az első az elsődleges, a második a további választásoké. */
@Immutable
class Accent(val strong: Color, val strong2: Color, val on: Color = Color.White) { val brush = Brush.horizontalGradient(listOf(strong, strong2)) }

val LocalAccent = staticCompositionLocalOf { Accent(Color(0xFF3F5BE0), Color(0xFF7D43D8)) }

private fun scheme(p: Preset, dark: Boolean): ColorScheme {
    fun c(k: String) = p.color(dark, k)
    val bg = c("bg"); val card = c("card"); val card2 = c("card2"); val ink = if (dark) Color(0xFFF5F6FF) else lerp(Color(0xFF14151F), c("strong"), 0.12f)
    val on = if (dark) lerp(bg, Color.Black, 0.3f) else Color.White; val b1 = lerp(card2, c("strong"), if (dark) 0.5f else 0.14f); val b2 = lerp(card2, c("strong2"), if (dark) 0.5f else 0.16f)
    return (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c("primary"), onPrimary = on, primaryContainer = b1, onPrimaryContainer = ink, secondary = c("secondary"), onSecondary = on, secondaryContainer = b2, onSecondaryContainer = ink,
        tertiary = Color(if (dark) 0xFFFFC46B else 0xFF8A5100), onTertiary = if (dark) Color(0xFF3A2400) else Color.White, tertiaryContainer = Color(if (dark) 0xFF52390F else 0xFFFFE3C2), onTertiaryContainer = Color(if (dark) 0xFFFFE9CC else 0xFF2C1600),
        background = bg, onBackground = ink, surface = bg, onSurface = ink, surfaceVariant = card2, onSurfaceVariant = lerp(ink, bg, 0.27f), surfaceTint = c("primary"),
        surfaceContainerLowest = if (dark) lerp(bg, Color.Black, 0.3f) else Color.White, surfaceContainerLow = lerp(bg, card, 0.5f), surfaceContainer = card, surfaceContainerHigh = lerp(card, card2, 0.5f), surfaceContainerHighest = card2,
        outline = lerp(ink, bg, 0.45f), outlineVariant = lerp(ink, bg, 0.78f), inversePrimary = c("strong"),
    )
}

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

/** scheme: egy színvilág kódja vagy "system", ekkor a telefon háttérképének színei (Android 12-től). */
@Composable
fun AppTheme(mode: String = "dark", scheme: String = "blue_purple", content: @Composable () -> Unit) {
    val dark = when (mode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val ctx = LocalContext.current
    val own = PRESETS.firstOrNull { it.code == scheme } ?: PRESETS.first()
    val colors = if (scheme == "system" && Build.VERSION.SDK_INT >= 31) (if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)) else remember(own, dark) { scheme(own, dark) }
    val accent = if (scheme == "system" && Build.VERSION.SDK_INT >= 31) Accent(colors.primary, colors.primary, colors.onPrimary) else remember(own, dark) { Accent(own.color(dark, "strong"), own.color(dark, "strong2")) }
    // a rendszersáv ikonjai az app színéhez igazodjanak, ne a telefon beállításához
    val act = LocalActivity.current
    SideEffect { act?.window?.let { w -> WindowCompat.getInsetsController(w, w.decorView).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark } } }
    CompositionLocalProvider(LocalData provides remember(dark) { DataColors(dark) }, LocalAccent provides accent) {
        MaterialTheme(colors, shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp)), typography = Type, content = content)
    }
}
