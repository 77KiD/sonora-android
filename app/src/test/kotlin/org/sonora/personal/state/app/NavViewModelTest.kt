package org.sonora.personal.state.app

import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.personal.data.Container
import org.sonora.personal.data.DetailRequest
import org.sonora.personal.data.Genre
import org.sonora.personal.data.Messages
import org.sonora.personal.data.PlaybackRepository
import org.sonora.personal.data.PlaybackState
import org.sonora.personal.data.PlayerMode
import org.sonora.personal.data.Pref
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.SettingsRepository
import org.sonora.personal.data.ToastMessage
import org.sonora.personal.data.UiText
import org.sonora.personal.data.plain
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay

/** The page switch of main-2 §1.4 and §1.6 and Back of main-5 §4.3, without a window. */
class NavViewModelTest {
    /** The view preferences as a map, the status line as a field, and a player with or without a song. */
    private class World(stored: Map<String, Any> = emptyMap()) {
        val prefs = HashMap(stored)
        var notice: UiText? = plain("syncing")
        val playing = MutableStateFlow(PlaybackState())

        val settings = object : SettingsRepository {
            @Suppress("UNCHECKED_CAST")
            override fun <T : Any> get(pref: Pref<T>): T = (prefs[pref.key] as T?) ?: pref.default
            override fun <T : Any> set(pref: Pref<T>, value: T) {
                prefs[pref.key] = value
            }
            override fun <T : Any> flow(pref: Pref<T>) = MutableStateFlow(get(pref))
            override fun has(pref: Pref<*>): Boolean = pref.key in prefs
        }

        val messages = object : Messages {
            override val toasts = MutableSharedFlow<ToastMessage>()
            override val notice = MutableStateFlow<UiText?>(null)
            override fun toast(text: UiText, long: Boolean) = Unit
            override fun toast(id: Int, vararg args: Any) = Unit
            override fun notice(text: UiText?) {
                this@World.notice = text
            }
        }

        val container: Container = answering(
            "getSettings" to settings,
            "getMessages" to messages,
            "getPlayback" to answering<PlaybackRepository>("getState" to playing),
        )

        /** An interface that answers the calls named and no other. */
        inline fun <reified T : Any> answering(vararg answers: Pair<String, Any>): T {
            val known = answers.toMap()
            return Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
                known[method.name] ?: error("not in this test: ${method.name}")
            } as T
        }
    }

    private fun detail(title: String) =
        Destination.Detail(DetailRequest.Songs(plain("Album"), title, "", null, tracks = emptyList()))

    @Test fun startsOnHomeUnlessTheLastPageIsAsked() {
        assertEquals(Destination.Home, NavViewModel(World().container).state.value.current.destination)
        val last = World(mapOf(Prefs.StartPage.key to "home", Prefs.LastPage.key to "songs"))
        assertEquals(Destination.Home, NavViewModel(last.container).state.value.current.destination)
        val resumed = World(mapOf(Prefs.StartPage.key to "last", Prefs.LastPage.key to "subscriptions"))
        assertEquals(Destination.Artists, NavViewModel(resumed.container).state.value.current.destination)
        val unknown = World(mapOf(Prefs.StartPage.key to "last", Prefs.LastPage.key to "nowhere"))
        assertEquals(Destination.Home, NavViewModel(unknown.container).state.value.current.destination)
    }

    @Test fun openingRemembersTopPagesAndClearsTheStatusLine() {
        val world = World()
        val nav = NavViewModel(world.container)
        nav.open(Destination.Albums)
        assertEquals("albums", world.prefs[Prefs.LastPage.key])
        assertNull(world.notice)
        nav.open(Destination.Settings)
        assertEquals("albums", world.prefs[Prefs.LastPage.key])
    }

    @Test fun detailPagesStackUpToTwelveAndComeBackAsTheyWere() {
        val nav = NavViewModel(World().container)
        nav.open(Destination.Songs)
        nav.open(detail("first"))
        val first = nav.state.value.current
        assertEquals(Destination.Songs, nav.state.value.returnTo)
        assertTrue(nav.state.value.below.isEmpty())
        nav.open(detail("second"))
        assertEquals(listOf(first), nav.state.value.below)
        nav.goBack()
        assertEquals(first, nav.state.value.current)
        nav.goBack()
        assertEquals(Destination.Songs, nav.state.value.current.destination)
        repeat(15) { nav.open(detail("page $it")) }
        assertEquals(NavViewModel.MaxDetails, nav.state.value.below.size)
        assertEquals(detail("page 2"), nav.state.value.below.first().destination)
        nav.open(Destination.Home)
        assertTrue(nav.state.value.below.isEmpty())
    }

    @Test fun accountsReturnsToThePageUnderADetailPage() {
        val nav = NavViewModel(World().container)
        nav.open(Destination.Playlists)
        nav.open(detail("list"))
        nav.open(Destination.Accounts)
        assertTrue(nav.state.value.canGoBack)
        nav.goBack()
        assertEquals(Destination.Playlists, nav.state.value.current.destination)
        nav.open(Destination.Scrobbling)
        nav.goBack()
        assertEquals(Destination.Settings, nav.state.value.current.destination)
    }

    @Test fun backTakesOverlaysThenThePlayerThenThePages() {
        val world = World()
        val nav = NavViewModel(world.container)
        nav.open(Destination.GenrePage(Genre("Pop", "{}")))
        nav.show(Overlay.Queue)
        nav.show(Overlay.Queue)
        assertEquals(1, nav.state.value.overlays.size)
        assertTrue(nav.back())
        assertTrue(nav.state.value.overlays.isEmpty())
        nav.openPlayer()
        assertFalse(nav.state.value.playerOpen)
        assertTrue(nav.back())
        assertEquals(Destination.Search(), nav.state.value.current.destination)
        assertTrue(nav.back())
        assertEquals(Destination.Home, nav.state.value.current.destination)
        assertFalse(nav.back())
    }

    @Test fun theBarsLyricsKeyStoresTheViewEvenWithNothingToShow() {
        val world = World()
        val nav = NavViewModel(world.container)
        nav.openPlayer(PlayerMode.Lyrics)
        assertEquals("lyrics", world.prefs[Prefs.WideMode.key])
        assertFalse(nav.state.value.playerOpen)
    }

    @Test fun aSearchPageComesBackUnfocusedAndWithItsBoxAsItIs() {
        val nav = NavViewModel(World().container)
        nav.open(Destination.Search(query = "spotify:track:0123456789abcdefghijkl", focus = true))
        nav.open(detail("result"))
        assertEquals(Destination.Search(), nav.state.value.returnTo)
    }

    @Test fun backPassesAnOverlayThatDrawsNothing() {
        val nav = NavViewModel(World().container)
        nav.open(Destination.Songs)
        nav.open(detail("album"))
        val waiting = Overlay.PickPlayer()
        nav.show(waiting)
        val id = nav.state.value.overlays.single().id
        nav.quiet(id, true)
        nav.show(Overlay.Queue)
        // A drawer over the quiet overlay goes first, then the page goes back, and the overlay waits on.
        assertTrue(nav.back())
        assertEquals(listOf(waiting), nav.state.value.overlays.map { it.overlay })
        assertTrue(nav.back())
        assertEquals(Destination.Songs, nav.state.value.current.destination)
        assertTrue(nav.back())
        assertEquals(Destination.Home, nav.state.value.current.destination)
        assertFalse(nav.back())
        assertEquals(listOf(waiting), nav.state.value.overlays.map { it.overlay })
        // Once it draws again it is the first to go.
        nav.quiet(id, false)
        assertTrue(nav.back())
        assertTrue(nav.state.value.overlays.isEmpty())
        // An overlay already gone is not brought back.
        nav.quiet(id, true)
        assertTrue(nav.state.value.overlays.isEmpty())
    }
}
