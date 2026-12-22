package hu.runnerapp.core

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.serialization.Serializable
import org.w3c.dom.Element
import org.w3c.dom.Node

@Serializable
data class ParsedTrack(val start: String, val points: List<Point>)

val ISO_UTC: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS'Z'").withZone(ZoneOffset.UTC)

fun parseInstant(s: String): Instant {
    val x = s.trim()
    return runCatching { OffsetDateTime.parse(x).toInstant() }.getOrElse { java.time.LocalDateTime.parse(x).toInstant(ZoneOffset.UTC) }
}

object Gpx {
    private fun Element.local() = localName ?: tagName.substringAfter(':')
    private fun Element.children() = (0 until childNodes.length).map { childNodes.item(it) }.filter { it.nodeType == Node.ELEMENT_NODE }.map { it as Element }
    private fun Element.all(): Sequence<Element> = sequence { yield(this@all); for (c in children()) yieldAll(c.all()) }

    /** GPX és TCX; minden trkseg / Track új szegmens. */
    fun parse(text: String): ParsedTrack {
        require("<!DOCTYPE" !in text && "<!ENTITY" !in text) { "nem támogatott XML" }
        val root = try {
            DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(text.trimStart('\uFEFF').byteInputStream()).documentElement
        } catch (e: org.xml.sax.SAXException) {
            throw IllegalArgumentException("hibás XML", e)
        }
        val gpx = root.local() == "gpx"
        require(gpx || root.local() == "TrainingCenterDatabase") { "nem GPX vagy TCX fájl" }
        val raw = mutableListOf<Pair<Instant, Point>>()
        root.all().filter { it.local() == if (gpx) "trkseg" else "Track" }.forEachIndexed { s, seg ->
            for (p in seg.children().filter { it.local() == if (gpx) "trkpt" else "Trackpoint" }) {
                var lat = if (gpx) p.getAttribute("lat").toDoubleOrNull() else null
                var lon = if (gpx) p.getAttribute("lon").toDoubleOrNull() else null
                var time: Instant? = null
                var alt: Double? = null
                var hr: Double? = null
                var cad: Double? = null
                for (e in p.all()) {
                    if (e.children().isNotEmpty()) continue
                    val tx = e.textContent.trim().ifEmpty { null } ?: continue
                    when (e.local()) {
                        "time", "Time" -> time = parseInstant(tx)
                        "ele", "AltitudeMeters" -> alt = tx.toDouble()
                        "LatitudeDegrees" -> lat = tx.toDouble()
                        "LongitudeDegrees" -> lon = tx.toDouble()
                        "hr" -> hr = tx.toDouble()
                        "Value" -> if (!gpx) hr = tx.toDouble()
                        "cad", "Cadence", "RunCadence" -> cad = tx.toDouble().let { if (it > 0 && it < 120) it * 2 else it }
                    }
                }
                if (time != null && lat != null && lon != null) raw += time to Point(0.0, lat, lon, alt, hr, cad, s)
            }
        }
        require(raw.size >= 2) { "nincs időbélyeges útvonal a fájlban" }
        raw.sortBy { it.first }
        val t0 = raw[0].first
        return ParsedTrack(ISO_UTC.format(t0), raw.map { (t, p) -> p.copy(t = java.time.Duration.between(t0, t).toNanos() / 1e9) })
    }

    fun export(startIso: String, points: List<Point>, name: String = "Futás"): String {
        val t0 = parseInstant(startIso)
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
        val esc = name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<gpx version=\"1.1\" creator=\"RunnerAPP\" xmlns=\"http://www.topografix.com/GPX/1/1\" xmlns:gpxtpx=\"http://www.garmin.com/xmlschemas/TrackPointExtension/v1\">\n<trk><name>$esc</name>\n")
            points.forEachIndexed { i, p ->
                if (i == 0) append("<trkseg>\n") else if (p.seg != points[i - 1].seg) append("</trkseg><trkseg>\n")
                append(String.format(Locale.ROOT, "<trkpt lat=\"%.7f\" lon=\"%.7f\">", p.lat, p.lon))
                p.alt?.let { append(String.format(Locale.ROOT, "<ele>%.1f</ele>", it)) }
                append("<time>${fmt.format(t0.plusNanos((p.t * 1e9).toLong()))}</time>")
                val hr = p.hr.nz()?.let { "<gpxtpx:hr>${rint(it)}</gpxtpx:hr>" }.orEmpty()
                val cad = p.cad.nz()?.let { "<gpxtpx:cad>${rint(it / 2)}</gpxtpx:cad>" }.orEmpty()
                if (hr.isNotEmpty() || cad.isNotEmpty()) append("<extensions><gpxtpx:TrackPointExtension>$hr$cad</gpxtpx:TrackPointExtension></extensions>")
                append("</trkpt>\n")
            }
            append(if (points.isEmpty()) "</trk></gpx>" else "</trkseg></trk></gpx>")
        }
    }
}
