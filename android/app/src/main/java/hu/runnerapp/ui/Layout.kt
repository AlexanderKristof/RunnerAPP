package hu.runnerapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass

/** Ennyi hely kell egy kártyaoszlopnak; nagyobb betűméretnél arányosan több. */
private const val COLUMN_DP = 300
private const val GAP_DP = 12

typealias Cells = LazyStaggeredGridScope

/** Változik, ha a felhasználó átír egy küszöböt vagy listát: minden képernyő újrarajzolódik. */
val LocalConfig = staticCompositionLocalOf { 0 }

/** Az ablak mérete; forgatáskor, osztott képernyőnél és a hajtogatható telefon kinyitásakor azonnal követi a változást. */
@Composable
fun windowSize(): WindowSizeClass {
    val px = LocalWindowInfo.current.containerSize
    val d = LocalDensity.current
    return with(d) { WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(px.width.toDp().value, px.height.toDp().value) }
}

private val WindowSizeClass.low get() = !isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)
/** Oldalsó navigáció: széles ablaknál, vagy ha a fekvő telefonon kevés a magasság. */
val WindowSizeClass.rail get() = isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) || (low && isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND))
/** Két hasáb egymás mellett: a térkép és a hozzá tartozó grafikonok, jelentés. */
val WindowSizeClass.twoPane get() = rail
val WindowSizeClass.short get() = low

/** Görgethető kártyák: annyi oszlopban, amennyi kényelmesen kifér. */
@Composable
fun CardGrid(modifier: Modifier = Modifier, state: LazyStaggeredGridState = rememberLazyStaggeredGridState(), padding: PaddingValues = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp), maxColumns: Int = 3, content: Cells.() -> Unit) = BoxWithConstraints(modifier) {
    val w = (maxWidth.value - 32 + GAP_DP) / (COLUMN_DP * LocalDensity.current.fontScale + GAP_DP)
    LazyVerticalStaggeredGrid(StaggeredGridCells.Fixed(w.toInt().coerceIn(1, maxColumns)), Modifier.fillMaxSize(), state, padding, verticalItemSpacing = GAP_DP.dp, horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp), content = content)
}

/** A teljes szélességet elfoglaló elem (cím, választósor). */
fun Cells.wide(content: @Composable () -> Unit) = item(span = StaggeredGridItemSpan.FullLine) { content() }
