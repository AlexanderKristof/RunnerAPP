package hu.runnerapp

import hu.runnerapp.core.Point
import hu.runnerapp.health.*
import org.junit.Assert.*
import org.junit.Test

class HrMatchTest {
    private val pts = (0..600).map { Point(it.toDouble(), 47.0, 19.0) }

    @Test fun `interpolal es a nagy lyukat uresen hagyja`() {
        val m = HrMatch.merge(pts, listOf(Sample(0.0, 100.0), Sample(20.0, 140.0), Sample(400.0, 150.0), Sample(420.0, 150.0)), emptyList())
        assertEquals(120.0, m[10].hr!!, 0.0)
        assertEquals(140.0, m[60].hr!!, 0.0) // 40 mp-re az utolsó mintától
        assertNull(m[200].hr)
        assertEquals(150.0, m[410].hr!!, 0.0)
        assertTrue(HrMatch.coverage(m) in 0.2..0.4)
    }

    @Test fun `a meglevo adatot nem torli es a hibas mintat kiszuri`() {
        val m = HrMatch.merge(pts.map { it.copy(hr = 130.0) }, listOf(Sample(10.0, 0.0)), emptyList())
        assertTrue(m.all { it.hr == 130.0 })
    }

    @Test fun `kadencia lepesszam-idoszakokbol`() {
        val c = HrMatch.cadence(listOf(Steps(0.0, 60.0, 162), Steps(60.0, 120.0, 10), Steps(0.0, 1200.0, 3000)))
        assertEquals(1, c.size); assertEquals(162.0, c[0].v, 0.0); assertEquals(30.0, c[0].t, 0.0)
    }

    @Test fun `a seta pulzusa nem kerul a futashoz`() {
        val run = hu.runnerapp.data.Run(distance_m = 5070.0, duration_s = 1721.0)
        val walk = (0..90).map { Sample(1740.0 + it * 14, 118.0) }
        assertTrue(HrMatch.inside(walk, 1721.0).isEmpty()); assertTrue(HrMatch.inside(listOf(Sample(1600.0, 120.0), Sample(1650.0, 121.0), Sample(1700.0, 122.0)), 1721.0).isEmpty())
        val half = HrMatch.fill(run, walk, 185)
        assertNull(half.avg_hr); assertEquals(0, half.hr_matched); assertNull(half.avg_cadence); assertEquals(185, half.steps)
        // később megjön a többi
        val full = HrMatch.fill(half, (0..172).map { Sample(it * 10.0, 140.0 + it % 3) } + walk, 4675)
        assertEquals(141.0, full.avg_hr!!, 0.5); assertEquals(142.0, full.max_hr!!, 0.0); assertEquals(1, full.hr_matched); assertEquals(163.0, full.avg_cadence!!, 0.1)
        // üresebb olvasás nem ront el semmit
        val again = HrMatch.fill(full, emptyList(), null); assertEquals(full, again)
    }

    @Test fun `zonak utvonal nelkul`() {
        val z = HrMatch.zones((0..100).map { Sample(it * 10.0, if (it < 50) 135.0 else 150.0) }, listOf(105, 125, 145, 162, 180, 198))!!
        assertEquals(1000.0, z.sum(), 0.1); assertEquals(490.0, z[1], 10.0); assertNull(HrMatch.zones(emptyList(), listOf(1, 2, 3, 4, 5, 6)))
    }
}
