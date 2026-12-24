package org.sonora.personal.state.downloads

import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.DownloadsRepository
import org.sonora.personal.data.DownloadsState

/** clearDownloads' positive button, as the Downloads page asks for it. */
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadsViewModelTest {
    @Before fun mainIsTheTest() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun mainIsBack() = Dispatchers.resetMain()

    private val asked = ArrayList<List<Any?>>()
    private val downloads = object : DownloadsRepository {
        override val state: StateFlow<DownloadsState> = MutableStateFlow(DownloadsState())
        override fun can(track: Track) = true
        override fun has(track: Track) = true
        override fun waiting(track: Track) = false
        override fun metered() = false
        override fun want(tracks: List<Track>) {}
        override fun remove(track: Track) { asked += listOf("remove", track) }
        override suspend fun clear() { asked += listOf("clear") }
        override suspend fun clear(tracks: List<Track>) { asked += listOf("clear", tracks) }
        override fun size(bytes: Long) = ""
    }
    private val container = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Container::class.java)) { self, method, given ->
        when (method.name) {
            "getDownloads" -> downloads
            "equals" -> self === given[0]
            "hashCode" -> System.identityHashCode(self)
            "toString" -> "container"
            else -> error("not in this test: " + method.name)
        }
    } as Container

    @Test fun clearingHandsTheCountedSongsToTheRepositoryInOneGo() {
        val counted = listOf(Track("a", "A", "", "", "youtube", 0L), Track("b", "B", "", "", "youtube", 0L))
        DownloadsViewModel(container).clear(counted)
        assertEquals(listOf(listOf<Any?>("clear", counted)), asked)
    }
}
