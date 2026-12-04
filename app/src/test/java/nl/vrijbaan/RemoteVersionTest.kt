package nl.vrijbaan

import nl.vrijbaan.update.parseRemoteVersion
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteVersionTest {
    @Test
    fun leestHetBestandUitDeCi() {
        val remote = parseRemoteVersion("""{"versionCode": 57, "sha": "27d46b0"}""")
        assertEquals(57L, remote.versionCode)
        assertEquals("27d46b0", remote.sha)
    }

    @Test
    fun onbekendeVeldenEnGeenShaZijnPrima() {
        assertEquals(3L, parseRemoteVersion("""{"versionCode": 3, "nieuw": true}""").versionCode)
    }
}
