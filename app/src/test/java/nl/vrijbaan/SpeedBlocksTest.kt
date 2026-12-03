package nl.vrijbaan

import nl.vrijbaan.api.SpeedPoint
import nl.vrijbaan.ui.SpeedBand
import nl.vrijbaan.ui.speedBlocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedBlocksTest {

    private fun pts(vararg p: Pair<Double, Double>) = p.map { SpeedPoint(it.first, it.second) }

    @Test
    fun eachPointColoursTheRoadUntilTheNextAndEqualColoursMerge() {
        val blocks = speedBlocks(pts(-0.3 to 100.0, 0.5 to 98.0, 1.0 to 30.0, 1.5 to 10.0, 2.0 to 90.0), 3.0)
        assertEquals(listOf(SpeedBand.FREE, SpeedBand.JAM, SpeedBand.FREE), blocks.map { it.band })
        assertEquals(0.0, blocks[0].fromKm, 1e-9)
        assertEquals(1.0, blocks[1].fromKm, 1e-9)
        assertEquals(2.0, blocks[1].toKm, 1e-9)
        // Bij file de laagste snelheid, anders het gemiddelde.
        assertEquals(10.0, blocks[1].speedKmh!!, 1e-9)
        assertEquals(99.0, blocks[0].speedKmh!!, 1e-9)
        assertEquals(3.0, blocks.last().toKm, 1e-9)
    }

    @Test
    fun aShortJamStaysVisible() {
        val blocks = speedBlocks(pts(0.0 to 100.0, 0.5 to 100.0, 1.0 to 20.0, 1.3 to 100.0, 1.8 to 100.0), 2.0)
        val jam = blocks.single { it.band == SpeedBand.JAM }
        assertEquals(0.3, jam.lengthKm, 1e-9)
    }

    @Test
    fun aLongGapWithoutPointsIsGrey() {
        val blocks = speedBlocks(pts(0.0 to 100.0, 0.5 to 100.0, 3.0 to 100.0), 4.0)
        assertEquals(listOf(SpeedBand.FREE, SpeedBand.NO_DATA, SpeedBand.FREE), blocks.map { it.band })
        assertEquals(1.0, blocks[1].fromKm, 1e-9)  // 0,5 km na het laatste punt
        assertEquals(3.0, blocks[1].toKm, 1e-9)
        assertNull(blocks[1].speedKmh)
    }

    @Test
    fun blocksCoverTheWholeLookaheadWithoutOverlap() {
        val blocks = speedBlocks(Fixtures.ahead.speedPoints, 20.0)
        assertEquals(0.0, blocks.first().fromKm, 1e-9)
        assertEquals(20.0, blocks.last().toKm, 1e-9)
        blocks.zipWithNext().forEach { (a, b) -> assertEquals(a.toKm, b.fromKm, 1e-9) }
        assertTrue(blocks.zipWithNext().none { (a, b) -> a.band == b.band })
    }

    @Test
    fun noPointsMeansNoBlocks() {
        assertTrue(speedBlocks(emptyList(), 20.0).isEmpty())
    }
}
