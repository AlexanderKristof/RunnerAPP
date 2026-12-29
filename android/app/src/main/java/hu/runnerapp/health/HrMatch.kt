package hu.runnerapp.health

import hu.runnerapp.core.Point
import hu.runnerapp.core.RunAnalysis
import hu.runnerapp.core.mean
import hu.runnerapp.core.rnd
import hu.runnerapp.data.Run

/** Időbélyeges minta mp-ben a futás kezdetétől. */
class Sample(val t: Double, val v: Double)
/** Lépések egy időszakban (mp a kezdettől). */
class Steps(val from: Double, val to: Double, val count: Long)

object HrMatch {
    /** Legfeljebb ennyi mp-re lévő mintát használunk fel. */ private const val GAP = 45.0

    /** Lineáris interpoláció két közeli minta között; ha csak az egyik oldalon van közel, azt veszi. */
    fun at(s: List<Sample>, t: Double): Double? {
        if (s.isEmpty()) return null
        var i = s.binarySearchBy(t) { it.t }
        if (i >= 0) return s[i].v
        i = -i - 1
        val a = s.getOrNull(i - 1)?.takeIf { t - it.t <= GAP }
        val b = s.getOrNull(i)?.takeIf { it.t - t <= GAP }
        return if (a != null && b != null) a.v + (b.v - a.v) * (t - a.t) / (b.t - a.t) else a?.v ?: b?.v
    }

    /** Lépésszám-időszakokból percenkénti lépésszám; az 5 percnél hosszabb átlagok már nem mondanak semmit. */
    fun cadence(steps: List<Steps>): List<Sample> = steps.filter { it.to - it.from in 5.0..300.0 }.map { Sample((it.from + it.to) / 2, it.count * 60 / (it.to - it.from)) }.filter { it.v in 60.0..240.0 }.sortedBy { it.t }

    /** keep: a telefon saját lépésütemét az óra hiányosabb adata nem írja felül. */
    fun merge(points: List<Point>, hr: List<Sample>, cad: List<Sample>, keep: Boolean = false): List<Point> {
        val h = hr.filter { it.v in 30.0..240.0 }.sortedBy { it.t }
        val c = cad.filter { it.v in 0.0..300.0 }.sortedBy { it.t }
        return points.map { p -> p.copy(hr = at(h, p.t)?.let { rnd(it) } ?: p.hr, cad = p.cad?.takeIf { keep && it >= 60 } ?: at(c, p.t)?.let { rnd(it) } ?: p.cad) }
    }

    fun coverage(points: List<Point>) = if (points.isEmpty()) 0.0 else points.count { it.hr != null } / points.size.toDouble()

    /** Csak a futás idejére eső pulzus; az óra egy rekordja átnyúlhat a mellette lévő sétába. Üres, ha a futásnak a felét sem fogja át. */
    fun inside(hr: List<Sample>, dur: Double): List<Sample> = hr.filter { it.t in 0.0..dur && it.v in 30.0..240.0 }.sortedBy { it.t }.takeIf { it.size >= 3 && it.last().t - it.first().t >= dur / 2 }.orEmpty()

    /** Az órától átvett futás pulzusa és lépései. Meglévő adatot hiányzóra vagy kevesebbre nem cserél. */
    fun fill(r: Run, hr: List<Sample>, steps: Int?): Run {
        val v = inside(hr, r.duration_s).map { it.v }; val n = maxOf(steps ?: 0, r.steps ?: 0).takeIf { it > 0 }
        return r.copy(avg_hr = mean(v)?.let { rnd(it, 1) } ?: r.avg_hr, max_hr = v.maxOrNull() ?: r.max_hr, hr_matched = if (v.isEmpty()) r.hr_matched else 1, steps = n,
            avg_cadence = RunAnalysis.realCadence(r.distance_m, r.duration_s, n?.let { rnd(it / r.duration_s * 60, 1) }))
    }

    /** Zónaidők pulzusmintákból, ha a futáshoz nincs útvonal. */
    fun zones(hr: List<Sample>, bounds: List<Int>): List<Double>? {
        if (hr.size < 2) return null
        val z = DoubleArray(5)
        hr.zipWithNext { a, b -> if (b.t - a.t <= 60) z[hu.runnerapp.core.Profile.zoneOf(b.v, bounds) - 1] += b.t - a.t }
        return z.map { rnd(it, 1) }
    }
}
