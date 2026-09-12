package nl.vrijbaan.core.geo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class GeoTest {

    @Test
    fun `afstand klopt op de schaal van een wegvak`() {
        // 0,01 graad lengte op 52 graden noorderbreedte is ongeveer 685 m.
        val east = Geo.distanceMeters(52.0, 5.0, 52.0, 5.01)
        assertTrue(abs(east - 685.0) < 10.0, "verwacht ~685 m, was $east")

        // 0,01 graad breedte is overal ongeveer 1113 m.
        val north = Geo.distanceMeters(52.0, 5.0, 52.01, 5.0)
        assertTrue(abs(north - 1113.0) < 10.0, "verwacht ~1113 m, was $north")

        assertTrue(Geo.distanceMeters(52.0, 5.0, 52.0, 5.0) < 0.001)
    }

    @Test
    fun `kompasrichting gebruikt noord als nul en oost als negentig`() {
        assertTrue(abs(Geo.bearingDegrees(52.0, 5.0, 52.01, 5.0)) < 1.0)
        assertTrue(abs(Geo.bearingDegrees(52.0, 5.0, 52.0, 5.01) - 90.0) < 1.0)
        assertTrue(abs(Geo.bearingDegrees(52.0, 5.0, 51.99, 5.0) - 180.0) < 1.0)
        assertTrue(abs(Geo.bearingDegrees(52.0, 5.0, 52.0, 4.99) - 270.0) < 1.0)
    }

    @Test
    fun `hoekverschil telt om de noordgrens heen`() {
        assertTrue(abs(Geo.angleDifference(350.0, 10.0) - 20.0) < 0.001)
        assertTrue(abs(Geo.angleDifference(10.0, 350.0) - 20.0) < 0.001)
        assertTrue(abs(Geo.angleDifference(0.0, 180.0) - 180.0) < 0.001)
    }
}
