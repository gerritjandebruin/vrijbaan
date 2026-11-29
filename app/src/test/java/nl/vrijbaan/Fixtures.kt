package nl.vrijbaan

import nl.vrijbaan.api.AheadResponse
import nl.vrijbaan.api.Health
import nl.vrijbaan.api.Overview
import nl.vrijbaan.api.VrijbaanApi

/**
 * Echte antwoorden van de server (2026-11-29, A10 noord richting Watergraafsmeer met een file en
 * afgekruiste stroken), in src/test/resources. Zo testen de schermafbeeldingen ook het parsen.
 */
object Fixtures {
    private fun text(name: String): String =
        checkNotNull(Fixtures::class.java.getResource("/$name")) { "fixture $name ontbreekt" }.readText()

    val ahead: AheadResponse by lazy { VrijbaanApi.json.decodeFromString(text("ahead_on_road.json")) }
    val overview: Overview by lazy { VrijbaanApi.json.decodeFromString(text("overview.json")) }
    val health: Health by lazy { VrijbaanApi.json.decodeFromString(text("health.json")) }
}
