package org.sonora.personal.data.library

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.sonora.personal.Offline
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.LibraryEdit
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.SongSort
import org.sonora.personal.data.ToastMessage
import org.sonora.personal.data.UiAware
import org.sonora.personal.data.core.engine
import org.sonora.personal.data.text

/** The library, the playlists and the downloads over the engine's real stores. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryRepositoriesTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var c: LibraryTestContainer

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    private fun local(id: String, title: String, artist: String = "", album: String = "") = Track(id, title, artist, album, "local", 1000)
    private fun spotify(id: String, title: String, artist: String = "", album: String = "") = Track(id, title, artist, album, "spotify", 1000)

    @Before fun start() {
        LibraryTestContainer.forgetEngine()
        c = LibraryTestContainer(app)
    }

    @After fun end() {
        LibraryTestContainer.forgetEngine()
    }

    @Test fun theLibraryIsReadOnFirstUseAndShownBySourceAndSignIn() {
        c.engine.library.save(listOf(local("l1", "One", "A, B", "Disc"), local("l2", "Two", "a", "Disc")))
        c.engine.library.synced("spotify", listOf(spotify("s1", "Three", "A", "Disc")))
        c.signedOut.add("spotify")

        assertEquals("all", c.library.filter.value)
        val all = c.library.all.value
        assertTrue(all.loaded)
        assertEquals(listOf("One", "Two", "Three"), all.songs.map { it.title })
        // A signed-out service has nothing to show.
        assertEquals(listOf("One", "Two"), c.library.shown.value.songs.map { it.title })
        assertEquals(listOf("One"), c.library.filtered(listOf(all.songs[0], all.songs[2])).map { it.title })

        c.signedOut.clear()
        c.accounts.refresh()
        settle()
        assertSame(all.songs, c.library.shown.value.songs)

        c.library.setFilter("spotify")
        assertEquals(listOf("Three"), c.library.shown.value.songs.map { it.title })
        c.library.setFilter("local")
        assertEquals(listOf("One", "Two"), c.library.shown.value.songs.map { it.title })
        c.library.setFilter("all")

        runBlocking {
            // The album is told by its name and first artist, the artist without regard to case.
            assertEquals(listOf("One", "Three"), c.library.ownAlbum(all.songs[0]).map { it.title })
            assertEquals(listOf("Two"), c.library.ownAlbum(all.songs[1]).map { it.title })
            assertTrue(c.library.ownAlbum(local("x", "No album", "A")).isEmpty())
            assertEquals(listOf("One", "Two", "Three"), c.library.ownArtist("A").map { it.title })
            assertTrue(c.library.ownArtist("").isEmpty())
            c.signedOut.add("spotify")
            assertEquals(listOf("One"), c.library.ownAlbum(all.songs[0]).map { it.title })
        }
    }

    @Test fun aWriteBehindTheRepositoryIsFollowed() {
        assertTrue(c.library.all.value.songs.isEmpty())
        c.engine.library.save(listOf(local("l1", "One")))
        settle()
        assertEquals(listOf("One"), c.library.all.value.songs.map { it.title })
        c.engine.library.record(c.library.all.value.songs[0])
        settle()
        assertEquals(listOf("One"), c.library.shown.value.history.map { it.title })
        // A reading that brought the same songs keeps the list that was shown.
        val songs = c.library.all.value.songs
        c.library.invalidate()
        settle()
        assertSame(songs, c.library.all.value.songs)
    }

    @Test fun aFavoriteTurnsAtOnceAndIsKeptAsTheEngineKeepsIt() {
        val song = local("l1", "One")
        c.engine.library.save(listOf(song))
        assertFalse(c.library.isFavorite(song))
        assertTrue(c.library.all.value.loaded)

        c.library.toggleFavorite(song)
        assertTrue(c.library.isFavorite(song))
        assertEquals(setOf("local:l1"), c.library.all.value.favoriteKeys)
        assertEquals(listOf("One"), c.library.shown.value.favorites.map { it.title })
        assertTrue(app.getSharedPreferences("favorites", 0).contains("local:l1"))
        settle()
        assertTrue(c.library.isFavorite(song))

        c.library.toggleFavorite(song)
        assertFalse(c.library.isFavorite(song))
        assertTrue(c.library.all.value.favorites.isEmpty())
        settle()
        assertFalse(app.getSharedPreferences("favorites", 0).contains("local:l1"))
        assertTrue(c.library.shown.value.favorites.isEmpty())
    }

    @Test fun removingAndRetaggingASongTellAnOpenPage() {
        val one = local("l1", "One", "A", "Disc")
        val two = local("l2", "Two", "A", "Disc")
        c.engine.library.save(listOf(one, two))
        assertEquals(2, c.library.all.value.songs.size)
        val heard = ArrayList<LibraryEdit>()
        val listening = c.scopes.app.launch { c.library.edits.collect { heard.add(it) } }

        runBlocking {
            c.library.removeLocal(one)
            assertEquals(listOf("Two"), c.library.all.value.songs.map { it.title })
            assertEquals(listOf("l2"), c.engine.library.read().map { it.id })

            val next = c.library.retag(two, "Second", "B", "Other", false)
            assertEquals("Second", next.title)
            assertEquals("local:l2", next.key())
            assertEquals(listOf("Second"), c.library.all.value.songs.map { it.title })
            assertEquals(listOf(LibraryEdit.Removed(one), LibraryEdit.Retagged(next)), heard)
        }
        listening.cancel()
    }

    @Test fun aListKeepsItsOwnOrder() {
        assertEquals(SongSort.Default, c.library.sortOf(Prefs.SongSort))
        c.settings.set(Prefs.SongSort, "title_desc")
        c.settings.set(Prefs.DetailSort, "added_new")
        assertEquals(SongSort.TitleDesc, c.library.sortOf(Prefs.SongSort))
        assertEquals(SongSort.Default, c.library.sortOf(Prefs.FavoriteSort))
        assertEquals(SongSort.Default, c.library.sortOf(Prefs.DetailSort))

        val songs = listOf(local("b", "b"), local("a", "a"), local("c", "c"))
        runBlocking {
            assertSame(songs, c.library.sorted(songs, SongSort.Default))
            val sorted = c.library.sorted(songs, SongSort.Title)
            assertEquals(listOf("a", "b", "c"), sorted.map { it.title })
            assertSame(sorted, c.library.sorted(ArrayList(songs), SongSort.Title))
            // The first song the phone ever saw is the oldest of its own, the last the newest.
            assertEquals(listOf("c", "a", "b"), c.library.sorted(songs, SongSort.AddedNew).map { it.title })
            assertEquals(listOf("b", "a", "c"), c.library.sorted(songs, SongSort.AddedOld).map { it.title })
        }
    }

    @Test fun thePlaylistsAreReadServiceAfterServiceAndAListThatBreaksEndsItsServicesPart() {
        val road = JSONObject().put("id", "p1").put("title", "Road").put("source", "spotify").put("owner", "me").put("artwork", "")
        val album = JSONObject().put("id", "album:9").put("title", "Disc").put("source", "jellyfin").put("owner", "").put("artwork", "")
        app.getSharedPreferences("jellyfin_library", 0).edit().putString("playlists", JSONArray().put(album).toString()).commit()
        app.getSharedPreferences("spotify_library", 0).edit().putString("playlists", JSONArray().put(road).put("broken").put(road).toString()).commit()
        app.getSharedPreferences("youtube_library", 0).edit().putString("playlists", "not json").commit()

        val all = c.playlists.all.value
        assertEquals(listOf("spotify:p1", "jellyfin:album:9"), all.map { it.key })
        assertEquals(road.toString(), all[0].json)
        assertTrue(all[1].album)
        // The engine's own reading of one service passes over what is not a playlist and goes on.
        assertEquals(listOf("Road", "Road"), c.playlists.of("spotify").map { it.title })
        assertTrue(c.playlists.editable("local"))

        app.getSharedPreferences("spotify_library", 0).edit().clear().commit()
        assertEquals(2, c.playlists.all.value.size)
        c.playlists.reload()
        assertEquals(listOf("jellyfin:album:9"), c.playlists.all.value.map { it.key })
    }

    @Test fun aPlaylistOfThePhonesOwnSongsIsMadeChangedAndRead() {
        val one = local("l1", "One")
        val two = local("l2", "Two")
        c.engine.library.save(listOf(one, two))
        val heard = ArrayList<Playlist>()
        val listening = c.scopes.app.launch { c.playlists.edited.collect { heard.add(it) } }

        runBlocking {
            assertEquals(Outcome.Done(Unit), c.playlists.create("local", "Mine", one))
            val made = c.playlists.all.value.single()
            assertEquals("Mine", made.title)
            assertTrue(heard.isEmpty())

            // An added song reloads no open page, as addToPlaylist's job had no after; only a removal does.
            assertEquals(Outcome.Done(Unit), c.playlists.add(made, two))
            assertTrue(heard.isEmpty())
            // The songs are the library's own, as it names them now.
            val next = c.library.retag(two, "Second", "", "", false)
            assertEquals(Outcome.Done(listOf(c.engine.library.read()[0], next).map { it.title }),
                (c.playlists.tracks(made) as Outcome.Done).let { Outcome.Done(it.value.map { song -> song.title }) })
            c.library.removeLocal(one)
            assertEquals(listOf("Second"), (c.playlists.tracks(made) as Outcome.Done).value.map { it.title })

            assertEquals(Outcome.Done(Unit), c.playlists.remove(made, two))
            assertEquals(listOf(made), heard)
            assertTrue((c.playlists.tracks(made) as Outcome.Done).value.isEmpty())

            assertEquals(Outcome.Done(Unit), c.playlists.rename(made, "Yours"))
            assertEquals(listOf("Yours"), c.playlists.all.value.map { it.title })
            assertEquals(Outcome.Done(Unit), c.playlists.delete(made))
            assertTrue(c.playlists.all.value.isEmpty())

            // A playlist of a service that is not signed in cannot be read: that is said as a failed connection.
            val away = Playlist("subsonic", "", "Away", "", "", false, "{\"source\":\"subsonic\",\"title\":\"Away\"}")
            assertEquals(Outcome.Failed(text(R.string.network_error)), c.playlists.tracks(away))
        }
        listening.cancel()
    }

    @Test fun downloadsAreReadAtTheFirstLookAndFailuresAreSaidOnceToAWindowInFront() {
        val first = c.downloads.state.value
        assertEquals(1, first.revision)
        assertTrue(first.tracks.isEmpty())
        assertEquals(0L, first.bytes)
        assertEquals(0, first.pending)
        assertFalse(c.downloads.can(local("l1", "One")))
        assertFalse(c.downloads.has(local("l1", "One")))
        assertFalse(c.downloads.waiting(local("l1", "One")))
        assertEquals("1.0 MB", c.downloads.size(1048576L))

        val heard = ArrayList<ToastMessage>()
        val listening = c.scopes.app.launch { c.messages.toasts.collect { heard.add(it) } }
        assertNull(Offline.changed)
        (c.downloads as UiAware).uiResumed()
        val told = Offline.changed!!
        // What changed while nobody was told is read when the window comes to the front.
        assertEquals(2, c.downloads.state.value.revision)

        // Behind another app nobody can be told: the count stays.
        Offline.failures = 2
        c.front.value = false
        told.run()
        settle()
        assertTrue(heard.isEmpty())
        assertEquals(2, Offline.failures)
        assertEquals(3, c.downloads.state.value.revision)

        c.front.value = true
        told.run()
        settle()
        assertEquals(listOf(ToastMessage(text(R.string.download_failed, 2), true)), heard)
        assertEquals(0, Offline.failures)
        told.run()
        settle()
        assertEquals(1, heard.size)

        // Asking for songs starts the count again.
        Offline.failures = 3
        c.downloads.want(emptyList())
        assertEquals(0, Offline.failures)

        (c.downloads as UiAware).uiDestroyed()
        assertNull(Offline.changed)
        listening.cancel()
    }

    /** Puts a server's song on the phone as the engine keeps one: its file, and a line in the "offline" store. */
    private fun keep(track: Track, at: Long) {
        val dir = java.io.File(java.io.File(app.filesDir, "offline"), track.source).apply { mkdirs() }
        java.io.File(dir, track.id + ".mp3").writeBytes(ByteArray(8))
        val line = JSONObject().put("track", track.json()).put("file", track.id + ".mp3").put("at", at).put("bytes", 8)
        app.getSharedPreferences("offline", 0).edit().putString(track.key(), line.toString()).commit()
    }

    @Test fun clearingDownloadsTakesOffExactlyTheSongsTheQuestionCounted() {
        val one = Track("j1", "One", "", "", "jellyfin", 1000)
        val two = Track("j2", "Two", "", "", "jellyfin", 1000)
        val three = Track("j3", "Three", "", "", "jellyfin", 1000)
        keep(one, 1)
        keep(two, 2)
        val asked = Offline.list(app)
        assertEquals(listOf("Two", "One"), asked.map { it.title })
        // A song that arrives while the question is open is not part of what was counted.
        keep(three, 3)

        runBlocking { c.downloads.clear(asked) }
        assertEquals(listOf("Three"), Offline.list(app).map { it.title })

        runBlocking { c.downloads.clear() }
        assertTrue(Offline.list(app).isEmpty())
    }
}
