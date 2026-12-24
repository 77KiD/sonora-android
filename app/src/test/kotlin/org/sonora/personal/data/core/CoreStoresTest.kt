package org.sonora.personal.data.core

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.sonora.personal.R
import org.sonora.personal.data.FeedItem
import org.sonora.personal.data.Pin
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.ToastMessage
import org.sonora.personal.data.UiText
import org.sonora.personal.data.plain
import org.sonora.personal.data.text

/** The stores of the core: what is kept, in which words, and who hears of a change. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoreStoresTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val c = TestContainer(app)

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun aSettingIsReadAndWrittenAsTheTypeOfItsDefault() {
        assertEquals("system", c.settings.get(Prefs.Theme))
        assertEquals(true, c.settings.get(Prefs.SideOpen))
        assertEquals(300, c.settings.get(Prefs.CacheLimit))
        assertEquals(setOf("japanese", "chinese", "korean"), c.settings.get(Prefs.RomanizedScripts))
        assertFalse(c.settings.has(Prefs.TraditionalLyrics))

        c.settings.set(Prefs.Theme, "dark")
        c.settings.set(Prefs.SideOpen, false)
        c.settings.set(Prefs.CacheLimit, 1000)
        c.settings.set(Prefs.RomanizedScripts, setOf("korean"))
        c.settings.set(Prefs.TraditionalLyrics, false)

        val file = app.getSharedPreferences("view", 0)
        assertEquals("dark", file.getString("theme", null))
        assertEquals(false, file.getBoolean("side_open", true))
        assertEquals(1000, file.getInt("cache_limit", 0))
        assertEquals(setOf("korean"), file.getStringSet("romanized_scripts", null))
        assertTrue(c.settings.has(Prefs.TraditionalLyrics))
    }

    @Test fun aSettingsFlowFollowsEveryWriteToTheFile() {
        val wave = c.settings.flow(Prefs.Wave)
        assertSame(wave, c.settings.flow(Prefs.Wave))
        assertEquals(true, wave.value)

        c.settings.set(Prefs.Wave, false)
        assertEquals(false, wave.value)

        // The engine writes to the file behind the repository.
        app.getSharedPreferences("view", 0).edit().putBoolean("wave", true).apply()
        settle()
        assertEquals(true, wave.value)
    }

    @Test fun aValueOfAnotherTypeReadsAsTheDefault() {
        app.getSharedPreferences("view", 0).edit().putString("cache_limit", "many").apply()
        assertEquals(300, c.settings.get(Prefs.CacheLimit))
    }

    @Test fun aPinIsStoredAsTheOldBuildStoredIt() {
        assertTrue(c.pins.pins.value.isEmpty())

        assertTrue(c.pins.toggle(Pin.artist("Mitski")))
        assertEquals("""[{"kind":"artist","key":"Mitski","title":"Mitski"}]""", c.settings.get(Prefs.Pins))
        assertTrue(c.pins.pinned("artist", "Mitski"))
        assertFalse(c.pins.pinned("album", "Mitski"))

        val card = JSONObject().put("id", "p1").put("title", "Road").put("source", "spotify").put("owner", "me").put("artwork", "")
        assertTrue(c.pins.toggle(Pin.playlist(playlistOf(card))))
        val stored = JSONArray(c.settings.get(Prefs.Pins))
        assertEquals(2, stored.length())
        assertEquals("playlist", stored.getJSONObject(1).getString("kind"))
        assertEquals("spotify:p1", stored.getJSONObject(1).getString("key"))
        assertEquals("Road", stored.getJSONObject(1).getString("title"))
        assertEquals(card.toString(), stored.getJSONObject(1).getJSONObject("playlist").toString())
        assertEquals(listOf("Mitski", "Road"), c.pins.pins.value.map { it.title })
        assertEquals("spotify:p1", c.pins.pins.value[1].playlist?.key)

        assertFalse(c.pins.toggle(Pin.artist("Mitski")))
        assertEquals(listOf("Road"), c.pins.pins.value.map { it.title })
        assertFalse(c.pins.pinned("artist", "Mitski"))
    }

    @Test fun aPinOfTheFavoritesFromAnEarlierBuildIsPassedOverAndGoesWithTheNextWrite() {
        c.settings.set(
            Prefs.Pins,
            """[{"kind":"favorites","key":"favorites","title":""},{"kind":"album","key":"A\u0000B","title":"A","extra":1}]""",
        )
        assertEquals(listOf("album"), c.pins.pins.value.map { it.kind })

        c.pins.toggle(Pin.artist("X"))
        // What was stored with a pin stays with it.
        assertEquals(
            """[{"kind":"album","key":"A\u0000B","title":"A","extra":1},{"kind":"artist","key":"X","title":"X"}]""",
            c.settings.get(Prefs.Pins),
        )
    }

    @Test fun pinsThatCannotBeReadAreNoPins() {
        c.settings.set(Prefs.Pins, "not json")
        assertTrue(c.pins.pins.value.isEmpty())
    }

    @Test fun aToastReachesWhoeverListensAndIsDroppedOtherwise() {
        c.messages.toast(R.string.login)
        val heard = ArrayList<ToastMessage>()
        val listening = c.scopes.app.launch { c.messages.toasts.collect { heard.add(it) } }
        settle()
        assertTrue(heard.isEmpty())

        c.messages.toast(R.string.imported, 3)
        c.messages.toast(plain("short"), long = false)
        settle()
        assertEquals(listOf(ToastMessage(text(R.string.imported, 3), true), ToastMessage(plain("short"), false)), heard)
        listening.cancel()

        assertNull(c.messages.notice.value)
        c.messages.notice(text(R.string.loading))
        assertEquals(text(R.string.loading), c.messages.notice.value)
        c.messages.notice(null)
        assertNull(c.messages.notice.value)
    }

    @Test fun aCardBecomesAPlaylistAndBack() {
        val card = JSONObject().put("id", "album:7").put("title", "Blue").put("source", "deezer").put("owner", "Joni").put("artwork", "a")
        val playlist = playlistOf(card)
        assertEquals("deezer:album:7", playlist.key)
        assertEquals("Blue", playlist.title)
        assertEquals("Joni", playlist.owner)
        assertTrue(playlist.album)
        assertEquals(card.toString(), playlist.card().toString())
        assertFalse(playlistOf(JSONObject().put("id", "7").put("source", "deezer")).album)
    }

    @Test fun aShelfKeepsItsSongsAndCardsInOrderAndSkipsWhatCannotBeRead() {
        val song = JSONObject().put("id", "s1").put("title", "One").put("source", "youtube")
        val section = JSONObject().put("title", "Mixed").put(
            "items",
            JSONArray()
                .put(JSONObject().put("kind", "track").put("track", song))
                .put(JSONObject().put("kind", "track"))
                .put(JSONObject().put("kind", "album").put("id", "MPRE1").put("title", "Record").put("source", "youtube"))
                .put(JSONObject().put("kind", "playlist").put("id", "PL1").put("title", "List").put("source", "youtube"))
                .put(JSONObject().put("kind", "playlist").put("id", "album:9").put("title", "Marked").put("source", "deezer")),
        )
        val shelf = sectionOf(section)!!
        assertEquals("Mixed", shelf.title)
        assertEquals(4, shelf.items.size)
        assertEquals("youtube:s1", (shelf.items[0] as FeedItem.Song).track.key())
        // The card's sub line goes by the shelf's kind alone (homeCard); the page it opens by the card itself
        // (Catalog.album in loadPlaylist).
        val record = shelf.items[1] as FeedItem.Collection
        assertTrue(record.albumLabel)
        assertFalse(record.playlist.album)
        val list = shelf.items[2] as FeedItem.Collection
        assertFalse(list.albumLabel)
        assertFalse(list.playlist.album)
        val marked = shelf.items[3] as FeedItem.Collection
        assertFalse(marked.albumLabel)
        assertTrue(marked.playlist.album)
        // Made from a playlist alone, a card says what the playlist is.
        assertTrue(FeedItem.Collection(marked.playlist).albumLabel)
        assertEquals(listOf("youtube:s1"), shelf.songs.map { it.key() })

        assertNull(sectionOf(JSONObject().put("title", "Empty")))
        assertNull(sectionOf(JSONObject().put("title", "Unreadable").put("items", JSONArray().put(JSONObject().put("kind", "track")))))

        val feed = feedOf(JSONObject().put("quick_picks", JSONArray().put(song).put("no song")).put("sections", JSONArray().put(section).put(JSONObject())))
        assertEquals(listOf("youtube:s1"), feed.quickPicks.map { it.key() })
        assertEquals(1, feed.sections.size)
        assertTrue(tracksOf(null).isEmpty())
    }

    @Test fun aFailureIsNamedByItsKindAndTheStatusOfTheService() {
        assertEquals("android_read_failed HTTP 503", why(java.io.IOException("HTTP 503")))
        assertEquals("android_read_failed rejected", why(java.io.IOException("rejected")))
        assertEquals("android_read_failed", why(java.io.IOException("https://example.com/secret")))
        assertEquals("android_response_invalid", why(org.json.JSONException("bad")))
    }

    @Test fun aLanguageIsNamedInItself() {
        assertEquals("繁體中文", c.strings.languageName("zh-tw"))
        assertEquals("简体中文", c.strings.languageName("zh-CN"))
        assertEquals("日本語", c.strings.languageName("JA"))
        // Another spelling of a language the app carries.
        assertEquals("English", c.strings.languageName("en-GB"))
        assertEquals("Español", c.strings.languageName("es-419"))
        assertEquals("繁體中文", c.strings.languageName("zh-Hant-TW"))
        assertEquals("繁體中文", c.strings.languageName("zh-HK"))
        assertEquals("繁體中文", c.strings.languageName("zh-MO"))
        assertEquals("简体中文", c.strings.languageName("zh-Hans-TW"))
        assertEquals("简体中文", c.strings.languageName("zh-SG"))
        assertEquals("简体中文", c.strings.languageName("zh"))
        // A language neither carried nor downloaded, and no language at all.
        assertEquals("System", c.strings.languageName("de-AT"))
        assertEquals("System", c.strings.languageName(""))
    }

    @Test fun aTextIsResolvedWithoutAWindow() {
        assertEquals("Spotify", c.strings.string(R.string.spotify))
        assertEquals("3 songs added", c.strings.string(R.string.imported, 3))
        assertEquals("as typed", c.strings.resolve(plain("as typed")))
        assertEquals("Connect Spotify", c.strings.resolve(UiText.Res(R.string.scrobble_title, listOf(text(R.string.spotify)))))

        assertEquals(0, c.strings.revision.value)
        c.strings.packsChanged()
        assertEquals(1, c.strings.revision.value)
    }

    @Test fun theThemeChosenIsKeptAndItsColoursAreRead() {
        assertEquals("system", c.theme.theme.value.id)

        c.theme.choose("light")
        assertEquals("light", c.settings.get(Prefs.Theme))
        assertEquals("light", c.theme.theme.value.id)
        assertTrue(c.theme.theme.value.palette.light)

        c.theme.choose("dark")
        assertFalse(c.theme.theme.value.palette.light)
        assertFalse(c.theme.theme.value.palette.night)

        assertTrue(c.theme.isLink(" Sonora://theme/abc"))
        assertFalse(c.theme.isLink("https://example.com"))
    }

    @Test fun thePictureChosenIsKeptAsASquareAndCanBeRemoved() {
        assertNull(c.avatar.picture.value)

        val photo = File(app.cacheDir, "photo.png")
        FileOutputStream(photo).use { Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        // As a picker hands it over: an address only the phone's resolver can open.
        val chosen = Uri.parse("content://org.sonora.test/photo")
        shadowOf(app.contentResolver).registerInputStreamSupplier(chosen) { FileInputStream(photo) }
        val kept = runBlocking { c.avatar.set(chosen) }
        assertTrue(kept)
        val picture = c.avatar.picture.value
        assertNotNull(picture)
        assertEquals(256, picture!!.width)
        assertEquals(256, picture.height)
        assertTrue(File(app.filesDir, "avatar.jpg").isFile)
        assertFalse(File(app.filesDir, "avatar.part").exists())

        c.avatar.remove()
        assertNull(c.avatar.picture.value)
        assertFalse(File(app.filesDir, "avatar.jpg").exists())
    }

    @Test fun aPictureThatCannotBeReadChangesNothing() {
        val kept = runBlocking { c.avatar.set(Uri.fromFile(File(app.cacheDir, "nothing-here.png"))) }
        assertFalse(kept)
        assertNull(c.avatar.picture.value)
        assertFalse(File(app.filesDir, "avatar.jpg").exists())
    }
}
