package hu.runnerapp.ui

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import hu.runnerapp.core.Point
import hu.runnerapp.core.RunAnalysis
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource

/** Rajzolandó vonal: szakaszonként egy szín. */
class Stretch(val pts: List<Point>, val color: Color)
class Mark(val at: Point, val text: String, val color: Color)

/** Teszthez: a natív térkép helyett egyszerű rajz. */
val LocalMapStub = staticCompositionLocalOf { false }

/** Azonos színű, egymást követő pontok összevonása; szünetnél megszakad a vonal. */
fun stretches(pts: List<Point>, color: (Int) -> Color): List<Stretch> {
    val out = mutableListOf<Stretch>()
    var i = 1
    while (i < pts.size) {
        if (pts[i].seg != pts[i - 1].seg) { i++; continue }
        val c = color(i)
        val a = i - 1
        while (i < pts.size && pts[i].seg == pts[a].seg && color(i) == c) i++
        out += Stretch(pts.subList(a, i), c)
    }
    return out
}

private fun hex(c: Color) = String.format("#%06X", c.toArgb() and 0xFFFFFF)
private fun json(ls: List<Stretch>) = ls.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { s -> s.pts.joinToString(",", """{"type":"Feature","properties":{"c":"${hex(s.color)}"},"geometry":{"type":"LineString","coordinates":[""", "]}}") { "[${it.lon},${it.lat}]" } }
private fun dots(ps: List<Pair<Point, String>>) = ps.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { (p, i) -> """{"type":"Feature","properties":{"i":"$i"},"geometry":{"type":"Point","coordinates":[${p.lon},${p.lat}]}}""" }

private const val STYLE = """{"version":8,"sources":{"osm":{"type":"raster","tiles":["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],"tileSize":256,"maxzoom":19,"attribution":"© OpenStreetMap"}},"layers":[{"id":"osm","type":"raster","source":"osm"}]}"""

private var ready = false
private fun init(ctx: android.content.Context) {
    if (ready) return
    MapLibre.getInstance(ctx.applicationContext)
    // az OSM csempeszabályzata azonosítható klienst kér
    HttpRequestUtil.setOkHttpClient(OkHttpClient.Builder().addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", "RunnerAPP-Android (hu.runnerapp)").build()) }.build())
    ready = true
}

private fun badge(m: Mark, d: Float): Bitmap {
    val r = 12 * d
    val b = Bitmap.createBitmap((2 * r + 4 * d).toInt(), (2 * r + 4 * d).toInt(), Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG); val x = b.width / 2f
    p.color = android.graphics.Color.WHITE; c.drawCircle(x, x, r + 1.5f * d, p)
    p.color = m.color.toArgb(); c.drawCircle(x, x, r, p)
    p.color = android.graphics.Color.WHITE; p.textAlign = Paint.Align.CENTER; p.textSize = 12 * d; p.isFakeBoldText = true
    c.drawText(m.text, x, x - (p.ascent() + p.descent()) / 2, p)
    return b
}

/**
 * OpenStreetMap-térkép az útvonallal. under: a vonal alatti kiemelések (leggyorsabb, leglassabb km);
 * cursor: kiemelt pont; follow: élő követés; onTap: a legközelebbi útvonalpont indexe a track listában.
 */
@Composable
fun RouteMap(modifier: Modifier, lines: List<Stretch>, track: List<Point> = emptyList(), under: List<Stretch> = emptyList(), marks: List<Mark> = emptyList(), cursor: Point? = null, follow: Boolean = false, alpha: Float = 1f, width: Float = 5f, onTap: ((Int) -> Unit)? = null) {
    if (LocalMapStub.current) { Stub(modifier, lines, under, marks, cursor); return }
    val ctx = LocalContext.current
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val owner = LocalLifecycleOwner.current
    val tap = rememberUpdatedState(onTap); val trk = rememberUpdatedState(track)
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val view = remember { init(ctx); MapView(ctx).apply { onCreate(null) } }
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> when (e) { Lifecycle.Event.ON_START -> view.onStart(); Lifecycle.Event.ON_RESUME -> view.onResume(); Lifecycle.Event.ON_PAUSE -> view.onPause(); Lifecycle.Event.ON_STOP -> view.onStop(); else -> {} } }
        owner.lifecycle.addObserver(o)
        view.getMapAsync { m ->
            m.uiSettings.isRotateGesturesEnabled = false; m.uiSettings.isTiltGesturesEnabled = false; m.uiSettings.isLogoEnabled = false; m.uiSettings.isAttributionEnabled = false
            m.setStyle(Style.Builder().fromJson(STYLE)) { s ->
                for (n in listOf("under", "line", "marks", "cursor")) s.addSource(GeoJsonSource(n))
                s.addLayer(LineLayer("under", "under").withProperties(lineColor(toColor(get("c"))), lineWidth(width + 9), lineOpacity(0.55f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
                s.addLayer(LineLayer("casing", "line").withProperties(lineColor("#FFFFFF"), lineWidth(width + 3), lineOpacity(if (alpha < 1) 0f else 0.9f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
                s.addLayer(LineLayer("line", "line").withProperties(lineColor(toColor(get("c"))), lineWidth(width), lineOpacity(alpha), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
                s.addLayer(SymbolLayer("marks", "marks").withProperties(iconImage(get("i")), iconAllowOverlap(true), iconIgnorePlacement(true)))
                s.addLayer(CircleLayer("cursor", "cursor").withProperties(circleRadius(8f), circleColor("#111111"), circleStrokeWidth(3f), circleStrokeColor("#FFFFFF")))
                style = s
            }
            m.addOnMapClickListener { p ->
                val t = trk.value
                val i = t.indices.minByOrNull { RunAnalysis.haversine(t[it].lat, t[it].lon, p.latitude, p.longitude) }
                val near = i != null && m.projection.toScreenLocation(LatLng(t[i].lat, t[i].lon)).let { a -> val b = m.projection.toScreenLocation(p); (a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y) < 90f * 90f }
                if (near) tap.value?.invoke(i!!)
                near
            }
            map = m
        }
        onDispose { owner.lifecycle.removeObserver(o); view.onPause(); view.onStop(); view.onDestroy() }
    }
    LaunchedEffect(style, dark) { style?.getLayer("osm")?.setProperties(rasterBrightnessMax(if (dark) 0.6f else 1f), rasterSaturation(if (dark) -0.5f else 0f)) }
    LaunchedEffect(style, lines) { style?.getSourceAs<GeoJsonSource>("line")?.setGeoJson(json(lines)) }
    LaunchedEffect(style, under) { style?.getSourceAs<GeoJsonSource>("under")?.setGeoJson(json(under)) }
    LaunchedEffect(style, marks) {
        val s = style ?: return@LaunchedEffect
        val d = ctx.resources.displayMetrics.density
        marks.forEachIndexed { i, m -> s.addImage("m$i", badge(m, d)) }
        s.getSourceAs<GeoJsonSource>("marks")?.setGeoJson(dots(marks.mapIndexed { i, m -> m.at to "m$i" }))
    }
    LaunchedEffect(style, cursor) { style?.getSourceAs<GeoJsonSource>("cursor")?.setGeoJson(dots(listOfNotNull(cursor?.let { it to "" }))) }
    val key = if (follow) cursor else lines.size to lines.firstOrNull()?.pts?.firstOrNull()
    LaunchedEffect(map, style, key) {
        val m = map ?: return@LaunchedEffect
        if (follow) { cursor?.let { m.easeCamera(if (m.cameraPosition.zoom < 12) CameraUpdateFactory.newLatLngZoom(LatLng(it.lat, it.lon), 16.0) else CameraUpdateFactory.newLatLng(LatLng(it.lat, it.lon)), 600) }; return@LaunchedEffect }
        val all = lines.flatMap { it.pts }
        if (all.size < 2) return@LaunchedEffect
        val b = LatLngBounds.from(all.maxOf { it.lat } + 1e-4, all.maxOf { it.lon } + 1e-4, all.minOf { it.lat } - 1e-4, all.minOf { it.lon } - 1e-4)
        view.post { m.moveCamera(CameraUpdateFactory.newLatLngBounds(b, (32 * ctx.resources.displayMetrics.density).toInt())) }
    }
    Box(modifier) {
        AndroidView({ view }, Modifier.fillMaxSize())
        Text("© OpenStreetMap közreműködői", Modifier.align(Alignment.BottomEnd).background(Color.White.copy(alpha = 0.7f)).padding(4.dp, 1.dp), fontSize = 10.sp, color = Color.Black)
    }
}

@Composable
private fun Stub(modifier: Modifier, lines: List<Stretch>, under: List<Stretch>, marks: List<Mark>, cursor: Point?) {
    val bg = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(modifier.background(bg)) {
        val all = lines.flatMap { it.pts }.ifEmpty { return@Canvas }
        val k = cos(all[0].lat * PI / 180)
        val x0 = all.minOf { it.lon }; val x1 = all.maxOf { it.lon }; val y0 = all.minOf { it.lat }; val y1 = all.maxOf { it.lat }
        val s = min((size.width - 80) / max(1e-6, (x1 - x0) * k), (size.height - 80) / max(1e-6, y1 - y0))
        fun o(p: Point) = Offset((size.width / 2 + (p.lon - (x0 + x1) / 2) * k * s).toFloat(), (size.height / 2 - (p.lat - (y0 + y1) / 2) * s).toFloat())
        for ((ls, w) in listOf(under to 14.dp, lines to 5.dp)) for (l in ls) l.pts.zipWithNext { a, b -> drawLine(if (w == 14.dp) l.color.copy(alpha = 0.5f) else l.color, o(a), o(b), w.toPx(), StrokeCap.Round) }
        for (m in marks) drawCircle(m.color, 9.dp.toPx(), o(m.at))
        cursor?.let { drawCircle(Color.White, 11.dp.toPx(), o(it)); drawCircle(Color.Black, 8.dp.toPx(), o(it)) }
    }
}
