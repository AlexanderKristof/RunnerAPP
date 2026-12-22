package hu.runnerapp.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import hu.runnerapp.core.CoreJson
import kotlin.math.abs
import kotlin.math.min
import kotlinx.serialization.Serializable

val MUSCLES = linkedMapOf("chest" to "mell", "upper_back" to "felső hát", "lats" to "széles hátizom", "lower_back" to "alsó hát", "front_delts" to "elülső váll", "side_delts" to "oldalsó váll", "rear_delts" to "hátsó váll",
    "biceps" to "bicepsz", "triceps" to "tricepsz", "forearms" to "alkar", "abs" to "has", "obliques" to "ferde has", "glutes" to "farizom", "quads" to "combfeszítő", "hamstrings" to "combhajlító", "adductors" to "combközelítő", "calves" to "vádli")
val PATTERNS = linkedMapOf("squat" to "Guggolás", "hinge" to "Csípőhajlítás", "h_push" to "Vízszintes nyomás", "v_push" to "Függőleges nyomás", "h_pull" to "Vízszintes húzás", "v_pull" to "Függőleges húzás", "core" to "Törzs",
    "isolation" to "Izolált", "cardio" to "Kardió", "mobility" to "Mobilitás")
val MEASURES = linkedMapOf("reps" to "ismétlés", "weight" to "ismétlés + súly", "time" to "idő", "distance" to "táv")

@Serializable private data class BodyMap(val width: Float, val height: Float, val head: List<Float>, val outline: List<List<Float>>, val front: Map<String, List<List<Float>>>, val back: Map<String, List<List<Float>>>)
@Serializable data class Pose(val props: List<String>, val frames: List<List<List<Float>>>)

private var bodyCache: BodyMap? = null
private var poseCache: Map<String, Pose>? = null
private fun android.content.Context.asset(n: String) = assets.open(n).use { it.readBytes().decodeToString() }

private fun poly(pts: List<List<Float>>, s: Float, dx: Float, mirror: Boolean) = Path().apply {
    pts.forEachIndexed { i, (x, y) -> val px = dx + (if (mirror) 100 - x else x) * s; if (i == 0) moveTo(px, y * s) else lineTo(px, y * s) }
    close()
}

private fun inside(p: List<List<Float>>, x: Float, y: Float): Boolean {
    var c = false
    var j = p.lastIndex
    for (i in p.indices) {
        val (xi, yi) = p[i]; val (xj, yj) = p[j]
        if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) c = !c
        j = i
    }
    return c
}

/** Elöl- és hátulnézet egymás mellett; color adja az izom színét (null: alap). */
@Composable
fun MuscleMap(modifier: Modifier = Modifier, color: (String) -> Color?, onTap: ((String) -> Unit)? = null) {
    val ctx = LocalContext.current
    val b = remember { bodyCache ?: CoreJson.decodeFromString<BodyMap>(ctx.asset("body.json")).also { bodyCache = it } }
    val skin = MaterialTheme.colorScheme.surfaceContainerHighest
    val muscle = MaterialTheme.colorScheme.outlineVariant
    val tap = rememberUpdatedState(onTap)
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.Center) {
        val w = min(maxWidth.value, 340f).dp
        Canvas(Modifier.width(w).height(w * (b.height / (b.width * 2))).semantics { contentDescription = "Izomtérkép, elöl- és hátulnézet" }.then(if (onTap == null) Modifier else Modifier.pointerInput(Unit) {
            detectTapGestures { o ->
                val s = size.width / (b.width * 2)
                val back = o.x > size.width / 2f
                val x = o.x / s - if (back) b.width else 0f
                val m = min(x, b.width - x)
                val hit = (if (back) b.back else b.front).entries.firstOrNull { inside(it.value, m, o.y / s) }
                    ?: (if (back) b.back else b.front).entries.minByOrNull { (_, p) -> p.minOf { (px, py) -> abs(px - m) + abs(py - o.y / s) } }?.takeIf { (_, p) -> p.minOf { (px, py) -> abs(px - m) + abs(py - o.y / s) } < 8 }
                hit?.let { tap.value?.invoke(it.key) }
            }
        })) {
            val s = size.width / (b.width * 2)
            for ((i, side) in listOf(b.front, b.back).withIndex()) {
                val dx = i * b.width * s
                drawCircle(skin, b.head[2] * s, Offset(dx + b.head[0] * s, b.head[1] * s))
                for (m in listOf(false, true)) {
                    val o = poly(b.outline, s, dx, m)
                    drawPath(o, skin); drawPath(o, skin, style = Stroke(3 * s, join = StrokeJoin.Round))
                    for ((name, p) in side) { val q = poly(p, s, dx, m); val c = color(name) ?: muscle; drawPath(q, c); drawPath(q, c, style = Stroke(1.2f * s, join = StrokeJoin.Round)) }
                }
            }
        }
    }
}

/** A gyakorlat két végpontja közt mozgó pálcikaalak. */
@Composable
fun PoseView(anim: String, modifier: Modifier = Modifier, playing: Boolean = true, at: Float = 0f) {
    val ctx = LocalContext.current
    val pose = remember(anim) { (poseCache ?: CoreJson.decodeFromString<Map<String, Pose>>(ctx.asset("poses.json")).also { poseCache = it })[anim] } ?: return
    val f = if (playing) {
        val t = rememberInfiniteTransition(label = "póz")
        t.animateFloat(0f, 1f, infiniteRepeatable(keyframes { durationMillis = 2600; 0f at 0; 0f at 350 using EaseInOut; 1f at 1250; 1f at 1600 using EaseInOut; 0f at 2500 }), label = "f").value
    } else at
    val body = MaterialTheme.colorScheme.primary
    val far = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    val gear = MaterialTheme.colorScheme.tertiary
    val line = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.semantics { contentDescription = "Mozgás animációja" }) { pose(pose, f, body, far, gear, line) }
}

private fun DrawScope.pose(p: Pose, f: Float, body: Color, far: Color, gear: Color, line: Color) {
    val s = min(size.width / 112, size.height / 108)
    val ox = (size.width - 100 * s) / 2
    val oy = size.height - 102 * s
    val a = p.frames[0]; val b = p.frames[1]
    fun at(x: Float, y: Float) = Offset(ox + x * s, oy + y * s)
    val j = a.indices.map { at(a[it][0] + (b[it][0] - a[it][0]) * f, a[it][1] + (b[it][1] - a[it][1]) * f) }
    fun still(i: Int) = i < a.size && abs(a[i][0] - b[i][0]) < 4 && abs(a[i][1] - b[i][1]) < 4
    fun seg(x: Offset, y: Offset, c: Color, w: Float) = drawLine(c, x, y, w * s, StrokeCap.Round)
    val head = j[0]; val sh = j[1]; val hand = j[3]; val hip = j[4]
    val props = p.props
    if ("floor" in props) seg(at(-4f, 97f), at(104f, 97f), line, 1.4f)
    if ("wall" in props) (a.minOf { it[0] } - 7f).let { seg(at(it, 10f), at(it, 97f), line, 3f) }
    fun block(x: Float, y: Float, w: Float) = drawRoundRect(line, at(x - w / 2, y), Size(w * s, (97f - y) * s), CornerRadius(2 * s))
    if ("box" in props) listOf(6, 10, 3, 8).filter { still(it) && a[it][1] < 88 }.maxByOrNull { a[it][1] }?.let { block(a[it][0], a[it][1] + 5, 24f) }
    if ("bench" in props) {
        val on = listOf(1, 4, 6).filter { still(it) && a[it][1] in 40f..87f }.ifEmpty { listOf(3).filter { still(it) } }
        if (on.isNotEmpty()) {
            val x0 = on.minOf { a[it][0] } - 8; val x1 = on.maxOf { a[it][0] } + 8; val y = on.maxOf { a[it][1] } + 6
            seg(at(x0, y), at(x1, y), line, 4f); seg(at(x0 + 4, y), at(x0 + 4, 97f), line, 2f); seg(at(x1 - 4, y), at(x1 - 4, 97f), line, 2f)
        }
    }
    if ("rail" in props) { seg(at(a[3][0] - 14, a[3][1]), at(a[3][0] + 14, a[3][1]), line, 3f); seg(at(a[3][0] + 12, a[3][1]), at(a[3][0] + 12, 97f), line, 2.4f) }
    if ("highbar" in props) { seg(at(a[3][0] - 18, a[3][1]), at(a[3][0] + 18, a[3][1]), line, 3f) }
    if ("cable" in props || "band" in props) {
        // a rögzítési pont a kéz mozgásirányának ellentétes oldalán
        val dx = b[3][0] - a[3][0]; val dy = b[3][1] - a[3][1]
        val anchor = if (abs(dx) > abs(dy)) at(if (dx > 0) -2f else 102f, a[3][1]) else at(a[3][0], if (dy > 0) -2f else 97f)
        seg(anchor, hand, gear, if ("band" in props) 1.8f else 1f)
    }
    if ("bike" in props) { drawCircle(line, 13 * s, at(28f, 84f), style = Stroke(2.4f * s)); drawCircle(line, 13 * s, at(76f, 84f), style = Stroke(2.4f * s)); seg(at(28f, 84f), at(52f, 84f), line, 2f); seg(at(52f, 84f), hip, line, 2f); seg(at(76f, 84f), hand, line, 2f) }
    if (j.size > 7) { seg(sh, j[7], far, 6f); seg(j[7], j[8], far, 5.4f) }
    if (j.size > 9) { seg(hip, j[9], far, 7.4f); seg(j[9], j[10], far, 6.4f) }
    seg(sh, hip, body, 10f)
    seg(hip, j[5], body, 8f); seg(j[5], j[6], body, 7f)
    drawCircle(body, 7.4f * s, head)
    seg(sh, j[2], body, 6.6f); seg(j[2], hand, body, 6f)
    fun plate(c: Offset, r: Float) { drawCircle(gear, r * s, c, style = Stroke(3 * s)); drawCircle(gear, 2.2f * s, c) }
    if ("bar" in props) plate(hand, 9f)
    if ("barback" in props) plate(sh + Offset(-4 * s, -4 * s), 9f)
    if ("db" in props) for (h in listOfNotNull(hand, j.getOrNull(8)?.takeIf { still(8).not() || abs(a[8][1] - a[3][1]) < 6 })) { seg(h + Offset(-5 * s, 0f), h + Offset(5 * s, 0f), gear, 2.4f); seg(h + Offset(-6 * s, -3 * s), h + Offset(-6 * s, 3 * s), gear, 3.4f); seg(h + Offset(6 * s, -3 * s), h + Offset(6 * s, 3 * s), gear, 3.4f) }
    if ("kb" in props) { drawCircle(gear, 5.4f * s, hand + Offset(0f, 7 * s)); drawCircle(gear, 3 * s, hand + Offset(0f, 1 * s), style = Stroke(1.8f * s)) }
    if ("wheel" in props) drawCircle(gear, 7 * s, Offset(hand.x, at(0f, 89f).y), style = Stroke(3 * s))
}
