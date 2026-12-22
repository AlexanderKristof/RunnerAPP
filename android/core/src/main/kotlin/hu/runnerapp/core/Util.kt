package hu.runnerapp.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.floor
import kotlin.math.pow
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy

// A Python-mag (desktop/runnerapp/core) tükre. Az egyezést a shared/testdata esetei ellenőrzik.

@OptIn(ExperimentalSerializationApi::class)
val CoreJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = true
    namingStrategy = JsonNamingStrategy.SnakeCase
}

fun rnd(x: Double, n: Int = 0): Double {
    val k = 10.0.pow(n)
    return floor(x * k + 0.5) / k
}

fun rndN(x: Double?, n: Int = 0): Double? = x?.let { rnd(it, n) }

fun rint(x: Double): Int = floor(x + 0.5).toInt()

/** Magyar számformátum: tizedesvessző, fölösleges nullák nélkül. */
fun num(x: Double, n: Int = 1): String {
    var s = java.math.BigDecimal.valueOf(rnd(x, n)).setScale(n, java.math.RoundingMode.HALF_UP).toPlainString()
    if ('.' in s) s = s.trimEnd('0').trimEnd('.')
    return (if (s == "-0") "0" else s).replace('.', ',')
}

fun pace(sec: Double): String {
    val s = rint(sec)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

fun clock(sec: Double): String {
    val s = rint(sec)
    return if (s >= 3600) "${s / 3600}:${(s / 60 % 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}" else pace(sec)
}

fun mean(xs: List<Double>): Double? = if (xs.isEmpty()) null else xs.sum() / xs.size

fun day(s: String): LocalDate = LocalDate.parse(s.take(10))
fun addDays(s: String, n: Int): String = day(s).plusDays(n.toLong()).toString()
fun daysBetween(a: String, b: String): Int = ChronoUnit.DAYS.between(day(a), day(b)).toInt()

fun slope(xs: List<Double>, ys: List<Double>): Double? {
    if (xs.size < 2) return null
    val mx = xs.average()
    val my = ys.average()
    val d = xs.sumOf { (it - mx) * (it - mx) }
    return if (d > 0) xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / d else null
}

/** A Python „if x” megfelelője: a 0 hiányzó adatnak számít. */
internal fun Double?.nz(): Double? = this?.takeIf { it != 0.0 }

/** Tapasztalati szórás; egy elemnél 0. */
fun sd(xs: List<Double>): Double {
    if (xs.size < 2) return 0.0
    val m = xs.sum() / xs.size
    return kotlin.math.sqrt(xs.sumOf { (it - m) * (it - m) } / (xs.size - 1))
}

/** Egy szakasz a futásban: erre ugrik a térkép és a grafikon. */
@Serializable data class At(val km: Double? = null, val fromS: Double, val toS: Double)

/** severity: good / info / warn / alert; section: good / improve / week / food / next / missing; main: alapból látszik */
@Serializable
data class Finding(
    val rule: String, val severity: String, val text: String, val why: String, val section: String = "improve", val prio: Int = 0, val at: At? = null, val main: Boolean = true, val todo: String? = null,
)

/** Egy mért szám a jelentés elején. */
@Serializable data class Fact(val text: String, val why: String = "", val at: At? = null)
