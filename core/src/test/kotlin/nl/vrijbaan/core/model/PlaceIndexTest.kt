package nl.vrijbaan.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import nl.vrijbaan.core.ndw.VildExtract

class PlaceIndexTest {

    // Uittreksel zoals generatePlaces het schrijft (A2 rond Utrecht, VILD 6.14.A).
    private val csv = """
        # commentaar
        S;3105;A2;Utrecht;Amsterdam;-1
        P;A2;49.300;EXIT;5;Breukelen;3105
        P;A2;56.600;EXIT;6;Maarssen;3105
        P;A2;58.275;EXIT;7;Utrecht-Centrum;3105
        P;A2;60.650;STRUCTURE;;Leidsche Rijntunnel;3105
        P;A2;64.250;JUNCTION;;Oudenrijn;3105
    """.trimIndent()

    private val index = PlaceIndex.parse(csv.byteInputStream())

    @Test
    fun `labels zoals op de borden`() {
        val labels = listOf(49.3, 60.65, 64.25).map { index.nearest("A2", it)!!.label }
        assertEquals(listOf("afrit 5 Breukelen", "Leidsche Rijntunnel", "knp. Oudenrijn"), labels)
    }

    @Test
    fun `dichtstbijzijnde punt binnen het bereik`() {
        assertEquals("Maarssen", index.nearest("a2", 57.0)?.name)
        assertNull(index.nearest("A2", 70.0, maxKm = 2.0))
        assertNull(index.nearest("A12", 57.0))
    }

    @Test
    fun `op de linkerrijbaan rijd je richting Amsterdam, van Maarssen naar Breukelen`() {
        val here = index.describe("A2", 52.0, Carriageway.LEFT)
        assertEquals("Amsterdam", here.towards)
        assertEquals("Maarssen", here.previous?.name)
        assertEquals("Breukelen", here.next?.name)
    }

    @Test
    fun `op de rechterrijbaan rijd je richting Utrecht`() {
        val here = index.describe("A2", 52.0, Carriageway.RIGHT)
        assertEquals("Utrecht", here.towards)
        assertEquals("Breukelen", here.previous?.name)
        assertEquals("Maarssen", here.next?.name)
    }

    @Test
    fun `zonder rijrichting geen richtingnaam`() {
        assertNull(index.describe("A2", 52.0, Carriageway.UNKNOWN).towards)
    }

    @Test
    fun `een wegvak wordt omsloten door het punt ervoor en erna`() {
        val (from, to) = index.between("A2", 57.0, 59.0, Carriageway.RIGHT)
        assertEquals("Maarssen", from?.name)
        assertEquals("Leidsche Rijntunnel", to?.name)
    }
}

class VildExtractTest {

    private fun row(vararg pairs: Pair<String, String>): Map<String, String> = mapOf(*pairs)

    private val land = row("LOC_NR" to "50", "LOC_TYPE" to "A3.0", "FIRST_NAME" to "Nederland")
    private val belgie = row("LOC_NR" to "51", "LOC_TYPE" to "A3.0", "FIRST_NAME" to "België")
    private val gemeente = row("LOC_NR" to "60", "LOC_TYPE" to "A8.0", "FIRST_NAME" to "Utrecht", "AREA_REF" to "50")
    private val segment = row(
        "LOC_NR" to "3105", "LOC_TYPE" to "L4.0", "ROADNUMBER" to "A2",
        "FIRST_NAME" to "Utrecht", "SECND_NAME" to "Amsterdam",
    )

    private fun point(
        id: String,
        type: String,
        name: String,
        hecto: Int,
        posOff: String = "0",
        exit: String = "",
        area: String = "60",
        hectoChar: String = "",
    ) = row(
        "LOC_NR" to id, "LOC_TYPE" to type, "ROADNUMBER" to "A2", "FIRST_NAME" to name,
        "EXIT_NR" to exit, "HSTART_POS" to "${hecto + 5}", "HEND_POS" to "${hecto - 5}",
        "HSTART_NEG" to "-1", "HEND_NEG" to "-1", "HECTO_CHAR" to hectoChar,
        "LIN_REF" to "3105", "AREA_REF" to area, "POS_OFF" to posOff,
    )

    @Test
    fun `neemt knooppunten en afritten over met kilometer en richting van het wegvak`() {
        // Positieve richting (POS_OFF) wijst van Maarssen naar Breukelen: km loopt af.
        val rows = listOf(
            land, belgie, gemeente, segment,
            point("1", "P1.3", "Maarssen", 566, posOff = "2", exit = "6"),
            point("2", "P1.3", "Breukelen", 493, posOff = "3", exit = "5"),
            point("3", "P1.1", "Holendrecht", 358),
            point("4", "P1.14", "A2 vanuit Utrecht", 640, hectoChar = "f"),
            point("5", "P1.3", "Lixhe", 12, area = "51"),
        )
        val extract = VildExtract.extract(rows)
        assertEquals(listOf("Holendrecht", "Breukelen", "Maarssen"), extract.places.map { it.name })
        assertEquals(49.3, extract.places[1].kilometer, 1e-9)
        assertEquals(PlaceKind.JUNCTION, extract.places[0].kind)
        assertEquals("5", extract.places[1].exitNumber)
        assertEquals(false, extract.segments.single().kmIncreasesTowardsTo)
    }
}
