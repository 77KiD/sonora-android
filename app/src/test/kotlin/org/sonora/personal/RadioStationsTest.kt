package org.sonora.personal

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The internet radio stations a Subsonic server lists, read from its answer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RadioStationsTest {
    private fun read(stations: String): List<Track> =
        MediaServer.stations(JSONObject("""{"internetRadioStations":{"internetRadioStation":[$stations]}}"""))

    @Test
    fun aStationTakesTheCoverItsServerKeeps() {
        val station = read("""{"name":"Jazz","streamUrl":"https://radio.example/jazz","coverArt":"ra-1:2"}""").single()
        assertEquals("https://radio.example/jazz", station.id)
        assertEquals("Jazz", station.title)
        assertEquals(Radio.SOURCE, station.source)
        assertEquals("server:subsonic:ra-1:2", station.artwork)
    }

    @Test
    fun aStationWithNoCoverHasNone() {
        val covers = read(
            """{"name":"A","streamUrl":"https://radio.example/a"},
               {"name":"B","streamUrl":"https://radio.example/b","coverArt":" "},
               {"name":"C","streamUrl":"https://radio.example/c","coverArt":null}""",
        ).map { it.artwork }
        assertEquals(listOf("", "", ""), covers)
    }

    @Test
    fun aStationWithNoUsableAddressIsLeftOut() {
        assertTrue(read("""{"name":"Broken","streamUrl":"","coverArt":"ra-1"}""").isEmpty())
        assertTrue(MediaServer.stations(JSONObject()).isEmpty())
    }
}
