package hu.runnerapp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hu.runnerapp.core.clock
import hu.runnerapp.core.num
import java.time.LocalDate
import kotlin.math.*

/** Egy vonal: x szerint növekvő pontok; a null y megszakítja a vonalat. */
class Line(val name: String, val pts: List<Pair<Double, Double?>>, val color: Color, val dots: Boolean = false, val dashed: Boolean = false, val area: Boolean = false)
class Ref(val name: String, val value: Double)

private fun niceStep(range: Double, n: Int): Double {
    val raw = range / n
    val p = 10.0.pow(floor(log10(raw)))
    return p * listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * p >= raw * 0.999 }
}

/** Másodperces tengelyhez (tempó, idő) kerek lépések. */
private fun niceSeconds(range: Double, n: Int) = listOf(5, 10, 15, 30, 60, 120, 300, 600, 900, 1800, 3600).firstOrNull { it >= range / n }?.toDouble() ?: niceStep(range, n)

private fun nearest(pts: List<Pair<Double, Double?>>, x: Double): Pair<Double, Double?>? {
    if (pts.isEmpty()) return null
    var i = pts.binarySearchBy(x) { it.first }
    if (i < 0) i = -i - 1
    return listOfNotNull(pts.getOrNull(i - 1), pts.getOrNull(i)).minByOrNull { abs(it.first - x) }
}

private fun DrawScope.label(tm: TextMeasurer, s: String, x: Float, y: Float, style: TextStyle, ax: Float = 0f, ay: Float = 0.5f) {
    val l = tm.measure(s, style)
    drawText(l, topLeft = Offset((x - l.size.width * ax).coerceIn(0f, max(0f, size.width - l.size.width)), y - l.size.height * ay))
}

/**
 * Vonaldiagram húzható kurzorral és kétujjas nagyítással. A kurzor kívülről is állítható,
 * így több grafikon és a térkép együtt mozog. band: kiemelt sáv (tól, ig).
 */
@Composable
fun LineChart(
    lines: List<Line>, modifier: Modifier = Modifier, height: Dp = 160.dp, yFmt: (Double) -> String = { num(it, 0) }, xFmt: (Double) -> String = { num(it) }, invertY: Boolean = false, seconds: Boolean = false,
    refs: List<Ref> = emptyList(), cursor: Double? = null, onCursor: ((Double?) -> Unit)? = null, title: String? = null, zeroBased: Boolean = false, unit: String = "", xDates: Boolean = false, band: Pair<Double, Double>? = null,
    /** Az adat nélküli eleje és vége is látszik, így az egymás alatti grafikonok egy vonalba esnek. */ whole: Boolean = false,
) {
    val all = lines.flatMap { it.pts }.filter { it.second != null }
    if (all.isEmpty()) { Muted("Még nincs elég adat."); return }
    val xs = if (whole) lines.flatMap { it.pts } else all
    val x0 = xs.minOf { it.first }
    val x1 = xs.maxOf { it.first }.let { if (it - x0 < 1e-9) x0 + 1 else it }
    var view by remember(x0, x1) { mutableStateOf(x0 to x1) }
    var own by remember { mutableStateOf<Double?>(null) }
    val cur = if (onCursor != null) cursor else own
    val setCur = rememberUpdatedState<(Double?) -> Unit> { if (onCursor != null) onCursor(it) else own = it }
    val tm = rememberTextMeasurer()
    val cs = MaterialTheme.colorScheme
    val tick = TextStyle(cs.onSurfaceVariant, 11.sp)
    val surface = cs.surfaceContainer
    Column(modifier) {
        // fejléc: a kurzornál lévő értékek, külön buborék nélkül, így nem takarja az ujj
        Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.weight(1f))
            if (cur != null) {
                Text(xFmt(cur), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                lines.filter { !it.dashed || lines.size < 3 }.forEach { l -> nearest(l.pts, cur)?.second?.let { LegendItem(l.color, yFmt(it) + unit) } }
            } else if (lines.size > 1) lines.forEach { LegendItem(it.color, it.name) }
            if (view != x0 to x1) TextButton({ view = x0 to x1 }, contentPadding = PaddingValues(6.dp, 0.dp), modifier = Modifier.height(28.dp)) { Text("Teljes") }
        }
        Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = (title ?: lines.joinToString { it.name }) + " grafikon" }.pointerInput(x0, x1) {
            val left = 44.dp.toPx()
            fun toX(px: Float) = view.first + ((px - left) / (size.width - left)).coerceIn(0f, 1f) * (view.second - view.first)
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var mode = 0 // 1: kurzor, 2: nagyítás
                while (true) {
                    val e = awaitPointerEvent()
                    val pressed = e.changes.filter { it.pressed }
                    if (pressed.isEmpty()) { if (mode == 0 && e.changes.none { it.isConsumed }) setCur.value(toX(down.position.x)); break }
                    if (e.changes.any { it.isConsumed } && mode == 0) break
                    if (pressed.size >= 2) {
                        mode = 2
                        val c = toX(e.calculateCentroid().x)
                        val z = e.calculateZoom().toDouble()
                        val pan = -e.calculatePan().x / (size.width - left) * (view.second - view.first)
                        val span = ((view.second - view.first) / z).coerceIn((x1 - x0) / 50, x1 - x0)
                        val f = (c - view.first) / (view.second - view.first)
                        val a = (c - f * span + pan).coerceIn(x0, x1 - span)
                        view = a to a + span
                        e.changes.forEach { it.consume() }
                    } else if (mode != 2) {
                        val p = pressed[0].position
                        if (mode == 0) {
                            val dx = abs(p.x - down.position.x); val dy = abs(p.y - down.position.y)
                            if (dy > viewConfiguration.touchSlop && dy > dx) break
                            if (dx > viewConfiguration.touchSlop) mode = 1
                        }
                        if (mode == 1) { setCur.value(toX(p.x)); pressed[0].consume() }
                    }
                }
            }
        }) {
            val left = 44.dp.toPx(); val bottom = size.height - 18.dp.toPx(); val top = 6.dp.toPx()
            val (va, vb) = view
            val vis = all.filter { it.first in va..vb }.ifEmpty { all }.map { it.second!! } + refs.map { it.value }
            var lo = if (zeroBased) 0.0 else vis.min()
            var hi = vis.max()
            if (hi - lo < 1e-6) { lo -= 1; hi += 1 }
            val pad = (hi - lo) * 0.08
            if (!zeroBased) lo -= pad
            hi += pad
            var step = if (seconds) niceSeconds(hi - lo, 4) else niceStep(hi - lo, 4)
            // túl kis ingadozásnál tágítjuk a skálát, hogy a tengelyfeliratok ne ismétlődjenek
            for (k in 0 until 8) { if (yFmt(ceil(lo / step) * step) != yFmt((ceil(lo / step) + 1) * step)) break; val e = (hi - lo) / 2; if (!zeroBased) lo -= e; hi += e; step = if (seconds) niceSeconds(hi - lo, 4) else niceStep(hi - lo, 4) }
            fun px(x: Double) = (left + (x - va) / (vb - va) * (size.width - left - 6.dp.toPx())).toFloat()
            fun py(y: Double) = ((if (invertY) (y - lo) / (hi - lo) else (hi - y) / (hi - lo)) * (bottom - top) + top).toFloat()
            var g = ceil(lo / step) * step
            while (g <= hi) {
                drawLine(cs.outlineVariant.copy(alpha = 0.6f), Offset(left, py(g)), Offset(size.width, py(g)), 1f)
                label(tm, yFmt(g), left - 6.dp.toPx(), py(g), tick, 1f)
                g += step
            }
            val xs = if (xDates) listOf(va, (va + vb) / 2, vb) else { val st = if (abs(vb - va) > 200 && seconds.not()) niceStep(vb - va, 4) else niceStep(vb - va, 4); generateSequence(ceil(va / st) * st) { it + st }.takeWhile { it <= vb }.toList() }
            xs.forEachIndexed { i, x -> label(tm, xFmt(x), px(x), size.height - 6.dp.toPx(), tick, if (xDates) i / 2f else if (px(x) > size.width - 30.dp.toPx()) 1f else 0.5f) }
            clipRect(left - 7.dp.toPx(), 0f, size.width, bottom + 4.dp.toPx()) {
                // kijelölt szakasz
                if (band != null) drawRect(cs.tertiary.copy(alpha = 0.22f), Offset(px(band.first), top), androidx.compose.ui.geometry.Size((px(band.second) - px(band.first)).coerceAtLeast(3.dp.toPx()), bottom - top))
                for (r in refs) {
                    drawLine(cs.onSurfaceVariant, Offset(left, py(r.value)), Offset(size.width, py(r.value)), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
                    label(tm, "${r.name} ${yFmt(r.value)}", size.width - 4.dp.toPx(), py(r.value) - 9.dp.toPx(), tick, 1f)
                }
                for (l in lines) {
                    val p = Path()
                    var open = false
                    var firstX = 0f; var lastX = 0f
                    for ((x, y) in l.pts) {
                        if (y == null) { open = false; continue }
                        lastX = px(x)
                        if (open) p.lineTo(lastX, py(y)) else { p.moveTo(lastX, py(y)); firstX = lastX }
                        open = true
                    }
                    if (l.area && l.pts.none { it.second == null }) {
                        val a = Path().apply { addPath(p); lineTo(lastX, bottom); lineTo(firstX, bottom); close() }
                        drawPath(a, l.color.copy(alpha = 0.10f))
                    }
                    drawPath(p, l.color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = if (l.dashed) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())) else null))
                    if (l.dots || l.pts.size == 1) for ((x, y) in l.pts) if (y != null) { drawCircle(surface, 6.dp.toPx(), Offset(px(x), py(y))); drawCircle(l.color, 4.dp.toPx(), Offset(px(x), py(y))) }
                }
                if (cur != null && cur in va..vb) {
                    drawLine(cs.onSurface.copy(alpha = 0.5f), Offset(px(cur), top), Offset(px(cur), bottom), 1.dp.toPx())
                    for (l in lines) nearest(l.pts, cur)?.let { (_, y) -> if (y != null) { drawCircle(surface, 7.dp.toPx(), Offset(px(cur), py(y))); drawCircle(l.color, 5.dp.toPx(), Offset(px(cur), py(y))) } }
                }
            }
            drawLine(cs.outlineVariant, Offset(left, bottom), Offset(size.width, bottom), 1f)
        }
    }
}

/** xFmt dátumtengelyhez: epoch-nap → „márc. 5.” */
val epochFmt: (Double) -> String = { huDate(LocalDate.ofEpochDay(it.roundToLong()).toString()) }
fun epoch(date: String): Double = LocalDate.parse(date.take(10)).toEpochDay().toDouble()

/** Oszlopdiagram; megérintve a fejlécben látszik az érték. colors: oszloponként eltérő szín (pl. kiemelt leggyorsabb km). */
@Composable
fun BarChart(
    values: List<Pair<String, Double>>, modifier: Modifier = Modifier, height: Dp = 150.dp, color: Color = LocalData.current.blue, colors: List<Color>? = null, fmt: (Double) -> String = { num(it) }, title: String? = null,
    ref: Ref? = null, floor: Double = 0.0, selected: Int? = null, onSelect: ((Int) -> Unit)? = null, detail: ((Int) -> String)? = null,
) {
    if (values.isEmpty() || values.all { it.second <= floor }) { if (title != null) Text(title, style = MaterialTheme.typography.titleSmall); Muted("Még nincs elég adat."); return }
    var own by remember { mutableStateOf<Int?>(null) }
    val sel = selected ?: own
    val tm = rememberTextMeasurer()
    val cs = MaterialTheme.colorScheme
    val tick = TextStyle(cs.onSurfaceVariant, 11.sp)
    val grow = remember(values.size) { Animatable(0f) }
    LaunchedEffect(values.size) { grow.animateTo(1f, tween(450)) }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            sel?.let { i -> values.getOrNull(i)?.let { Text(detail?.invoke(i) ?: "${it.first}: ${fmt(it.second)}", style = MaterialTheme.typography.bodySmall) } }
        }
        Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = title.orEmpty() + ": " + values.joinToString { "${it.first} ${fmt(it.second)}" } }.pointerInput(values.size) {
            detectTapGestures { o ->
                val left = 44.dp.toPx()
                val i = ((o.x - left) / (size.width - left) * values.size).toInt()
                if (i in values.indices) { own = i; onSelect?.invoke(i) }
            }
        }) {
            val left = 44.dp.toPx(); val bottom = size.height - 18.dp.toPx(); val top = 14.dp.toPx()
            val hi = max(values.maxOf { it.second }, ref?.value ?: 0.0).let { it + (it - floor) * 0.05 }
            fun py(v: Double) = (bottom - (v - floor) / (hi - floor) * (bottom - top)).toFloat()
            val step = niceStep(hi - floor, 3)
            var g = ceil(floor / step) * step
            while (g <= hi) { drawLine(cs.outlineVariant.copy(alpha = 0.6f), Offset(left, py(g)), Offset(size.width, py(g)), 1f); label(tm, fmt(g), left - 6.dp.toPx(), py(g), tick, 1f); g += step }
            val slot = (size.width - left) / values.size
            val w = min(slot - 2.dp.toPx(), 24.dp.toPx()).coerceAtLeast(1f)
            val every = ceil(42.dp.toPx() / slot).toInt().coerceAtLeast(1)
            values.forEachIndexed { i, (name, v) ->
                val x = left + slot * i + (slot - w) / 2
                val y = bottom - (bottom - py(max(v, floor))) * grow.value
                val r = CornerRadius(min(4.dp.toPx(), w / 2))
                val c = colors?.getOrNull(i) ?: color
                if (bottom - y > 0.5f) drawPath(Path().apply { addRoundRect(RoundRect(x, y, x + w, bottom, topLeftCornerRadius = r, topRightCornerRadius = r)) }, if (sel == null || sel == i) c else c.copy(alpha = 0.45f))
                if (i % every == 0) label(tm, name, left + slot * (i + 0.5f), size.height - 6.dp.toPx(), tick, 0.5f)
            }
            if (ref != null) {
                drawLine(cs.onSurfaceVariant, Offset(left, py(ref.value)), Offset(size.width, py(ref.value)), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
                label(tm, "${ref.name} ${fmt(ref.value)}", size.width - 2.dp.toPx(), py(ref.value) - 9.dp.toPx(), tick, 1f)
            }
            drawLine(cs.outlineVariant, Offset(left, bottom), Offset(size.width, bottom), 1f)
        }
    }
}

class Slice(val name: String, val value: Double, val color: Color, val text: String)

@Composable
fun Donut(slices: List<Slice>, center: String, sub: String = "", modifier: Modifier = Modifier) {
    val total = slices.sumOf { it.value }
    val empty = MaterialTheme.colorScheme.surfaceContainerHighest
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Box(Modifier.size(128.dp), Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(8.dp)) {
                val w = 16.dp.toPx()
                val n = slices.count { it.value > 0 }
                if (total <= 0) drawArc(empty, 0f, 360f, false, style = Stroke(w))
                val gap = if (n > 1) (2.dp.toPx() / (size.width / 2) * 180 / PI).toFloat() else 0f
                var a = -90f
                for (s in slices) if (s.value > 0) { val sw = (s.value / total * 360).toFloat(); drawArc(s.color, a + gap / 2, max(0.5f, sw - gap), false, style = Stroke(w)); a += sw }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(center, style = MaterialTheme.typography.titleLarge); if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
            slices.forEach { s -> Row(verticalAlignment = Alignment.CenterVertically) { Dot(s.color); Spacer(Modifier.width(8.dp)); Text(s.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(s.text, style = MaterialTheme.typography.bodyMedium) } }
        }
    }
}

@Composable
fun ZonesDonut(zones: List<Double>, bounds: List<Int>, sub: String = "összesen") {
    val c = LocalData.current.zones
    Donut(zones.mapIndexed { i, z -> Slice("Z${i + 1} · ${bounds[i]}–${bounds[i + 1]}", z, c[i], if (zones.sum() > 0) "${num(z / zones.sum() * 100, 0)}% · ${clock(z)}" else "–") }, clock(zones.sum()), sub)
}

/** GitHub-stílusú naptár: 26 hét, hetente egy oszlop. */
@Composable
fun CalendarHeat(byDay: Map<String, Double>, weeks: Int = 18, describe: (String, Double) -> String) {
    val today = LocalDate.now()
    val start = today.minusDays(today.dayOfWeek.value - 1L).minusWeeks(weeks - 1L)
    val hi = byDay.values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    val ramp = LocalData.current.ramp
    val none = MaterialTheme.colorScheme.surfaceContainerHighest
    var sel by remember { mutableStateOf<LocalDate?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Muted(sel?.let { describe(it.toString(), byDay[it.toString()] ?: 0.0) } ?: "Az elmúlt $weeks hét. Koppints egy napra a részletekért.")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cell = maxWidth / weeks
            Canvas(Modifier.fillMaxWidth().height(cell * 7).pointerInput(weeks) {
                detectTapGestures { o -> val c = size.width / weeks.toFloat(); val d = start.plusDays((o.x / c).toLong() * 7 + (o.y / c).toLong().coerceIn(0, 6)); if (d <= today) sel = d }
            }) {
                val c = size.width / weeks
                for (w in 0 until weeks) for (d in 0..6) {
                    val date = start.plusDays(w * 7L + d)
                    if (date > today) continue
                    val v = byDay[date.toString()] ?: 0.0
                    drawRoundRect(if (v <= 0) none else ramp[min(4, (v / hi * 5).toInt())], Offset(w * c + 1.dp.toPx(), d * c + 1.dp.toPx()), Size(c - 2.dp.toPx(), c - 2.dp.toPx()), CornerRadius(3.dp.toPx()))
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) { Text("kevés", style = MaterialTheme.typography.bodySmall); (listOf(none) + ramp).forEach { Dot(it, 12.dp) }; Text("sok", style = MaterialTheme.typography.bodySmall) }
    }
}
