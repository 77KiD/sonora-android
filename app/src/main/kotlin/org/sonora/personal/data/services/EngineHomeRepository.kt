package org.sonora.personal.data.services

import android.os.Looper
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.sonora.personal.SpotifyLibrary
import org.sonora.personal.SyncDiagnostics
import org.sonora.personal.WebAccount
import org.sonora.personal.WebMusic
import org.sonora.personal.data.Container
import org.sonora.personal.data.HomeFeed
import org.sonora.personal.data.HomeFeedState
import org.sonora.personal.data.HomeRepository
import org.sonora.personal.data.Sources
import org.sonora.personal.data.UiAware
import org.sonora.personal.data.core.engine
import org.sonora.personal.data.core.feedOf

/** Each service's home page as the service itself lays it out, kept for half an hour (the old `homeFeed`,
 *  `forgetHome`, `homeFile` and the fields `homeFeeds`, `homeRead`, `homeText`, `homeLoading`, `homeFailed`,
 *  `homeGuest`, `homeFailedAt`, `homeAgain`, `homeKept`, `homeWarm`). Sonora opens on the page as it was last
 *  read, kept on the phone, and reads it again behind when it is old. Everything but the reading itself runs on
 *  the main thread. */
internal class EngineHomeRepository(private val c: Container) : HomeRepository, UiAware {
    /** A page as it is kept on the phone: when it was read, whether as a guest, and the page. */
    private class Kept(val at: Long, val guest: Boolean, val json: JSONObject, val feed: HomeFeed)

    /** What a service answered, made ready behind for the main thread to take in. */
    private class Answer(
        val json: JSONObject?,
        val text: String?,
        /** The page to show, when the answer holds one: at least one shelf. */
        val feed: HomeFeed?,
        /** The text of the page that was shown when the asking began, where none was kept. */
        val shownText: String?,
    )

    private val flows = ConcurrentHashMap<String, MutableStateFlow<HomeFeedState>>()

    private val feeds = HashMap<String, JSONObject>()
    private val pages = HashMap<String, HomeFeed>()
    private val texts = HashMap<String, String>()
    private val read = HashMap<String, Long>()
    private val loading = HashMap<String, Job>()
    private val failed = HashSet<String>()
    private val guest = HashSet<String>()
    /** When a home page last failed to load: it is not asked for again at every showing, only after a while. */
    private val failedAt = HashMap<String, Long>()
    /** The services whose home page was asked to be read again, by pulling the page down, and has not been yet. */
    private val again = HashSet<String>()
    /** The services whose kept home page was looked for. */
    private val kept = HashSet<String>()
    /** The kept pages being read behind while the window is built, for the first page to find them read. */
    private val warm = HashMap<String, Deferred<Kept?>>()
    /** The services whose kept page is still being read: what is to be done about them waits for it. */
    private val opening = HashMap<String, Job>()
    private var warmed = false

    override fun feed(provider: String): StateFlow<HomeFeedState> = flow(provider)

    /** The window is being made: the kept pages are read behind it. They are small, and the first page drawn is
     *  usually home. */
    override fun uiCreated() {
        if (warmed) return
        warmed = true
        for (provider in WARMED) {
            if (provider !in kept) warm[provider] = c.scopes.app.async(c.scopes.io) { readKept(provider) }
        }
    }

    override fun touch(provider: String) = onMain {
        if (provider == Sources.SPOTIFY && !c.engine.spotify.ready) return@onMain
        if (provider in opening) return@onMain
        if (!feeds.containsKey(provider) && kept.add(provider)) open(provider) else look(provider)
    }

    override fun again(provider: String) = onMain {
        again.add(provider)
        failed.remove(provider)
        failedAt.remove(provider)
        publish(provider)
    }

    /** A signed-out account's home page is not kept, on the phone or in the window. An answer still on its way
     *  is one for the account that went, and is dropped. */
    override fun forget(provider: String) = onMain {
        feeds.remove(provider)
        pages.remove(provider)
        texts.remove(provider)
        read.remove(provider)
        loading.remove(provider)?.cancel()
        opening.remove(provider)?.cancel()
        file(provider).delete()
        publish(provider)
    }

    /** Takes in the page kept on the phone, then looks whether it is to be read again. With the page read
     *  already, all of it happens before this returns. */
    private fun open(provider: String) {
        val reading = warm.remove(provider) ?: c.scopes.app.async(c.scopes.io) { readKept(provider) }
        val job = c.scopes.app.launch(start = CoroutineStart.UNDISPATCHED) {
            val was = reading.await()
            opening.remove(provider)
            if (was != null) {
                feeds[provider] = was.json
                pages[provider] = was.feed
                read[provider] = was.at
                if (was.guest) guest.add(provider)
            }
            look(provider)
        }
        if (job.isActive) {
            opening[provider] = job
            publish(provider)
        }
    }

    /** Asks the service for its page when there is none, when the one there is old, a guest's, or was asked to
     *  be read again; not within a minute of a failure, and never twice at once. */
    private fun look(provider: String) {
        val spotify = provider == Sources.SPOTIFY
        if (spotify && !c.engine.spotify.ready) {
            publish(provider)
            return
        }
        val feed = feeds[provider]
        val at = read[provider]
        val now = System.currentTimeMillis()
        var old = again.remove(provider)
        if (at == null || now - at > OLD_AFTER) old = true
        // A page read before the YouTube account was back is a guest's page: it is read again as the account's.
        val apple = WebAccount.`is`(provider)
        val signed = spotify || apple || c.engine.youtube.ready
        if (!spotify && feed != null && signed && provider in guest) old = true
        val failure = failedAt[provider]
        val wait = failure != null && now - failure < RETRY_AFTER
        if ((feed == null || old) && !wait && provider !in loading) fetch(provider, signed)
        publish(provider)
    }

    private fun fetch(provider: String, signed: Boolean) {
        val shown = feeds[provider]
        val shownText = texts[provider]
        val job = c.scopes.app.launch(start = CoroutineStart.LAZY) {
            val mine = coroutineContext.job
            val answer = withContext(c.scopes.io) { ask(provider, signed, shown, shownText, mine) }
            // Unless a newer asking took this one's place, which only forgetting the page brings about.
            if (loading[provider] === mine) loading.remove(provider)
            val found = answer.json
            // The same page read again changes nothing on screen, so it is not shown again.
            val showing = feeds[provider]
            var showingText = texts[provider]
            if (showingText == null && showing != null && found != null) {
                // Written out behind already, unless the page shown is no longer the one it was then.
                showingText =
                    if (showing === shown && answer.shownText != null) answer.shownText else showing.toString()
            }
            val same = found != null && showing != null && answer.text == showingText
            val page = answer.feed
            val time = System.currentTimeMillis()
            if (found != null && answer.text != null && page != null) {
                feeds[provider] = found
                texts[provider] = answer.text
                read[provider] = time
                if (!same || provider !in pages) pages[provider] = page
                if (signed) guest.remove(provider) else guest.add(provider)
                failed.remove(provider)
                failedAt.remove(provider)
            } else {
                // The page read before, if any, stays and keeps being shown.
                failed.add(provider)
                failedAt[provider] = time
            }
            publish(provider)
        }
        loading[provider] = job
        job.start()
    }

    /** Asks the service, behind. A page that holds something is written out here, behind, to tell whether the
     *  page changed: a page is hundreds of kilobytes. */
    private fun ask(provider: String, signed: Boolean, shown: JSONObject?, shownText: String?, asking: Job): Answer {
        val got: JSONObject? = try {
            when {
                provider == Sources.SPOTIFY -> SpotifyLibrary.home(c.app)
                WebAccount.`is`(provider) -> WebMusic.home(c.app, provider)
                // YouTube Music answers as a guest when nobody is signed in.
                else -> c.engine.youtube.home()
            }
        } catch (e: Exception) {
            Log.w("Sonora", "home " + provider + " " + SyncDiagnostics.code(e))
            null
        }
        if (got == null) return Answer(null, null, null, null)
        val text = got.toString()
        val sections = got.optJSONArray("sections")
        val full = sections != null && sections.length() > 0
        if (full && asking.isActive) {
            try {
                val whole = JSONObject().put("at", System.currentTimeMillis()).put("guest", !signed).put("feed", got)
                file(provider).writeBytes(whole.toString().toByteArray(Charsets.UTF_8))
            } catch (ignored: Exception) {
            }
        }
        val names = StringBuilder()
        for (at in 0 until (sections?.length() ?: 0)) {
            val section = sections?.optJSONObject(at)
            names.append(section?.optString("title")).append("(")
                .append(section?.optJSONArray("items")?.length() ?: 0).append(") ")
        }
        val quick = got.optJSONArray("quick_picks")?.length() ?: 0
        Log.i("Sonora", "home $provider: quick $quick, $names")
        return Answer(
            json = got,
            text = text,
            feed = if (full) feedOf(got) else null,
            shownText = if (shownText == null && shown != null) shown.toString() else null,
        )
    }

    /** The page kept on the phone, or null when there is none that can be read. */
    private fun readKept(provider: String): Kept? = try {
        val whole = JSONObject(file(provider).readBytes().toString(Charsets.UTF_8))
        val was = whole.optJSONObject("feed")
        if (was != null && was.optJSONArray("sections") != null) {
            Kept(whole.optLong("at"), whole.optBoolean("guest"), was, feedOf(was))
        } else {
            null
        }
    } catch (none: Exception) {
        null
    }

    private fun file(provider: String): File = File(c.app.cacheDir, "home-$provider.json")

    private fun flow(provider: String): MutableStateFlow<HomeFeedState> =
        flows[provider] ?: MutableStateFlow(HomeFeedState()).let { made -> flows.putIfAbsent(provider, made) ?: made }

    private fun publish(provider: String) {
        flow(provider).value = HomeFeedState(
            feed = pages[provider],
            loading = provider in loading || provider in opening,
            failed = provider in failed,
        )
    }

    /** Everything kept here is touched on the main thread only; a call from elsewhere is brought over. */
    private fun onMain(work: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) work() else c.scopes.app.launch { work() }
    }

    private companion object {
        const val OLD_AFTER = 30 * 60 * 1000L
        const val RETRY_AFTER = 60_000L
        /** The pages read while the window is built. The others are read when they are first shown. */
        val WARMED = arrayOf(Sources.YOUTUBE, Sources.SPOTIFY)
    }
}
