package org.sonora.personal.data.accounts

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.webkit.CookieManager
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.sonora.personal.MediaServer
import org.sonora.personal.NativeBridge
import org.sonora.personal.Offline
import org.sonora.personal.R
import org.sonora.personal.SpotifyWeb
import org.sonora.personal.SyncDiagnostics
import org.sonora.personal.WebAccount
import org.sonora.personal.WebLoginActivity
import org.sonora.personal.WebMusic
import org.sonora.personal.YouTubeLoginActivity
import org.sonora.personal.data.Container
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.Sources
import org.sonora.personal.data.core.engine
import org.sonora.personal.data.core.why
import org.sonora.personal.data.text

/** What the Streaming services page shows of the accounts beyond whether each is signed in: the YouTube Music
 *  profile's name ("" when it is not signed in), the line under each server's name (MediaServer.name), whether a
 *  Spotify Client ID is set (account.web()) and whether Spotify Connect can be reached (SpotifyWeb.ready). */
@Immutable
data class AccountDetails(
    val youtubeName: String = "",
    val serverNames: Map<String, String> = emptyMap(),
    val spotifyClientSet: Boolean = false,
    val spotifyConnect: Boolean = false,
)

/** One of the YouTube Music accounts or channels the signed-in Google account may go on as. */
@Immutable
data class YouTubeIdentity(val name: String, val page: String)

/** One profile of a Deezer family plan; [current] = the one the session is on. */
@Immutable
data class DeezerProfile(val id: String, val name: String, val detail: String, val current: Boolean)

/** What the Spotify Client ID dialog shows: the id kept now and the three things the developer dashboard asks. */
@Immutable
data class SpotifyClientInfo(val id: String, val packageName: String, val fingerprint: String, val redirect: String)

/** The engine's side of signing services in and out, the listener's picture and the sync diagnostics (main-3
 *  §1.7-§1.11, main-2 §1.22, main-4 §1.14.3). Everything that must outlive the screen that asked runs on the
 *  application scope and says how it ended with a toast. */
interface SignInRepository {
    suspend fun details(): AccountDetails

    /** SpotifyWeb.clientId, the package, SpotifyWeb.fingerprint and SpotifyWeb.REDIRECT. */
    fun spotifyClient(): SpotifyClientInfo
    /** SpotifyWeb.clientId: the id kept now, "" for none. */
    fun clientId(): String
    /** SpotifyWeb.valid: exactly 32 characters of 0-9a-f. */
    fun validClient(id: String): Boolean
    /** A new Client ID ("" = none): drops a Spotify sync under way, stops a Spotify song, account.useClient,
     *  forgets the synced songs and the spotify_library file, then starts the sign-in when the id is not empty. */
    fun changeClient(id: String)
    /** Sign-out of Spotify, in the order of main-3 §1.7 item 4. */
    fun signOutSpotify()

    /** Opens YouTubeLoginActivity; on RESULT_OK AccountsRepository.youtubeSignedIn(). */
    fun signInYouTube()
    /** youtube.identities(). Failed carries R.string.youtube_read_failed. */
    suspend fun youtubeIdentities(): Outcome<List<YouTubeIdentity>>
    /** Goes on as another account or channel, then reads the library anew (selectYouTubeAccount step 4). */
    fun chooseYouTube(identity: YouTubeIdentity)
    /** Sign-out of YouTube Music, in the order of main-3 §1.9 item 3. */
    fun signOutYouTube()

    /** Opens WebLoginActivity for Deezer or Apple Music (the old request code 993) and does what its answer asked. */
    fun signInWeb(kind: String)
    /** Disconnect of a media server or web service, in the order of main-3 §1.10 item 6. */
    fun signOutServer(kind: String)
    /** WebMusic.deezerProfiles. Failed carries R.string.server_failed. */
    suspend fun deezerProfiles(): Outcome<List<DeezerProfile>>
    /** Goes on as another Deezer family profile and reads its library (main-3 §1.11). */
    fun switchDeezer(profile: DeezerProfile)

    /** avatarActions' two choosers: the phone's picture chooser, or a file. The picture taken is kept by
     *  AvatarRepository.set; a failure toasts R.string.avatar_failed. */
    fun pickAvatar(fromFile: Boolean)
    /** SyncDiagnostics.copy: a report to the clipboard; the engine shows its own toast. */
    fun copyDiagnostics()
}

val Container.signIn: SignInRepository get() = single(SignInRepository::class) { EngineSignInRepository(it) }

internal class EngineSignInRepository(private val c: Container) : SignInRepository {
    private val app get() = c.app

    override suspend fun details(): AccountDetails = withContext(c.scopes.io) {
        val youtube = c.engine.youtube
        val names = LinkedHashMap<String, String>()
        for (kind in MediaServer.KINDS) {
            names[kind] = try {
                if (MediaServer.ready(app, kind)) MediaServer.name(app, kind) else ""
            } catch (unreadable: Exception) {
                // A server address that does not parse names no host; the card then shows no second line.
                ""
            }
        }
        AccountDetails(
            youtubeName = if (youtube.ready) youtube.name() else "",
            serverNames = names,
            spotifyClientSet = c.engine.spotify.web(),
            spotifyConnect = SpotifyWeb.ready(app),
        )
    }

    override fun spotifyClient(): SpotifyClientInfo =
        SpotifyClientInfo(SpotifyWeb.clientId(app), app.packageName, SpotifyWeb.fingerprint(app), SpotifyWeb.REDIRECT)

    override fun clientId(): String = SpotifyWeb.clientId(app)

    override fun validClient(id: String): Boolean = SpotifyWeb.valid(id)

    override fun changeClient(id: String) {
        // A sync of the account signed in before is dropped: its answer must not land in the new one's library.
        c.sync.cancel(Sources.SPOTIFY)
        stopIfPlaying(Sources.SPOTIFY)
        c.engine.spotify.useClient(id)
        c.scopes.app.launch {
            forgetLibrary(Sources.SPOTIFY)
            c.accounts.refresh()
            // The sign-in starts with the new id; an empty one only removed the old.
            if (id.isNotEmpty()) c.accounts.loginSpotify()
        }
    }

    override fun signOutSpotify() {
        c.sync.cancel(Sources.SPOTIFY)
        c.home.forget(Sources.SPOTIFY)
        stopIfPlaying(Sources.SPOTIFY)
        c.engine.spotify.logout()
        filterBack(Sources.SPOTIFY)
        c.scopes.app.launch {
            forgetLibrary(Sources.SPOTIFY)
            c.accounts.refresh()
        }
    }

    override fun signInYouTube() {
        c.scopes.app.launch {
            val answer = c.platform.forResult(Intent(app, YouTubeLoginActivity::class.java)) ?: return@launch
            if (answer.resultCode == Activity.RESULT_OK) c.accounts.youtubeSignedIn()
        }
    }

    override suspend fun youtubeIdentities(): Outcome<List<YouTubeIdentity>> = withContext(c.scopes.io) {
        try {
            val found = c.engine.youtube.identities()
            val out = ArrayList<YouTubeIdentity>(found.length())
            for (at in 0 until found.length()) {
                val one = found.optJSONObject(at)
                out.add(YouTubeIdentity(one?.optString("name") ?: "", one?.optString("page_id") ?: ""))
            }
            Outcome.Done(out)
        } catch (e: Exception) {
            Log.w("Sonora", "youtube identities " + why(e))
            Outcome.Failed(text(R.string.youtube_read_failed))
        }
    }

    override fun chooseYouTube(identity: YouTubeIdentity) {
        c.sync.cancel(Sources.YOUTUBE)
        c.scopes.app.launch {
            val moved = c.sync.busyWhile(Sources.YOUTUBE) {
                withContext(c.scopes.io) {
                    try {
                        c.engine.youtube.selectPage(identity.page)
                        true
                    } catch (e: Exception) {
                        val stage = if (e is NativeBridge.RequestException) e.stage else "android"
                        SyncDiagnostics.record(app, "youtube", "select_channel", SyncDiagnostics.code(e), -1, stage)
                        false
                    }
                }
            }
            if (!moved) {
                c.messages.toast(R.string.youtube_login_failed)
                return@launch
            }
            forgetLibrary(Sources.YOUTUBE)
            // The profile's name is the new account's.
            c.accounts.refresh()
            c.sync.sync(Sources.YOUTUBE)
        }
    }

    override fun signOutYouTube() {
        c.sync.cancel(Sources.YOUTUBE)
        c.home.forget(Sources.YOUTUBE)
        // Playback is not stopped: the old sign-out of YouTube Music never did.
        c.engine.youtube.logout()
        filterBack(Sources.YOUTUBE)
        c.scopes.app.launch {
            forgetLibrary(Sources.YOUTUBE)
            // Every cookie of the app's web views goes, not only YouTube's.
            CookieManager.getInstance().removeAllCookies(null)
            c.accounts.refresh()
        }
    }

    override fun signInWeb(kind: String) {
        c.scopes.app.launch {
            val intent = Intent(app, WebLoginActivity::class.java).putExtra(WebLoginActivity.KIND, kind)
            val answer = c.platform.forResult(intent) ?: return@launch
            // Both home pages were read as a guest's or as another account's: whatever the answer, they go.
            c.home.forget(Sources.APPLEMUSIC)
            c.home.forget(Sources.DEEZER)
            val back = if (answer.resultCode == Activity.RESULT_OK) answer.data?.getStringExtra(WebLoginActivity.KIND) else null
            if (back != null && WebAccount.`is`(back)) {
                c.accounts.refresh()
                c.sync.sync(back)
            }
        }
    }

    override fun signOutServer(kind: String) {
        c.sync.cancel(kind)
        stopIfPlaying(kind)
        MediaServer.forget(app, kind)
        c.scopes.app.launch {
            withContext(c.scopes.io) { Offline.drop(app, kind) }
            if (WebAccount.`is`(kind)) c.home.forget(kind)
            if (kind == Sources.DEEZER) withContext(c.scopes.io) { app.getSharedPreferences("deezer", 0).edit().clear().apply() }
            forgetLibrary(kind)
            filterBack(kind)
            c.accounts.refresh()
        }
    }

    override suspend fun deezerProfiles(): Outcome<List<DeezerProfile>> = withContext(c.scopes.io) {
        val found: JSONArray = try {
            WebMusic.deezerProfiles(app)
        } catch (e: Exception) {
            Log.w("Sonora", "deezer profiles " + why(e))
            return@withContext Outcome.Failed(text(R.string.server_failed))
        }
        val out = ArrayList<DeezerProfile>(found.length())
        for (at in 0 until found.length()) {
            val one = found.optJSONObject(at)
            out.add(
                DeezerProfile(
                    one?.optString("id") ?: "",
                    one?.optString("name") ?: "",
                    one?.optString("detail") ?: "",
                    one?.optBoolean("current") ?: false,
                ),
            )
        }
        Outcome.Done(out)
    }

    override fun switchDeezer(profile: DeezerProfile) {
        val loading = text(R.string.loading)
        c.messages.notice(loading)
        c.scopes.app.launch {
            val moved = withContext(c.scopes.io) {
                try {
                    WebMusic.deezerSwitch(app, profile.id)
                    true
                } catch (e: Exception) {
                    Log.w("Sonora", "deezer switch " + why(e))
                    false
                }
            }
            if (c.messages.notice.value == loading) c.messages.notice(null)
            if (!moved) {
                c.messages.toast(R.string.deezer_profile_failed)
                return@launch
            }
            forgetLibrary(Sources.DEEZER)
            c.home.forget(Sources.DEEZER)
            // deezerFollowed = null; deezerFollowedAsked = false: the artists the old profile follows go.
            c.accounts.switched(Sources.DEEZER)
            c.messages.toast(R.string.deezer_profile_switched)
            c.accounts.refresh()
            c.sync.sync(Sources.DEEZER)
        }
    }

    override fun pickAvatar(fromFile: Boolean) {
        c.scopes.app.launch {
            val image = "image/*"
            val answer = if (fromFile) {
                c.platform.forResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(image))
            } else {
                // The phone's own picture chooser, which shows the gallery and asks for no permission; before
                // Android 13 the gallery app is asked instead. The file chooser stays for a picture kept elsewhere.
                val gallery = if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES).setType(image)
                else Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
                c.platform.forResult(gallery)
                    ?: c.platform.forResult(Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(image))
            }
            if (answer == null) {
                // Nothing on the phone could show a chooser.
                c.messages.toast(R.string.avatar_failed)
                return@launch
            }
            val picked = answer.data?.data
            if (answer.resultCode != Activity.RESULT_OK || picked == null) return@launch
            if (!c.avatar.set(picked)) c.messages.toast(R.string.avatar_failed)
        }
    }

    override fun copyDiagnostics() {
        SyncDiagnostics.copy(app)
    }

    /** The command "stop" to the phone's player, only while a song of that service is the phone's. */
    private fun stopIfPlaying(source: String) {
        if (c.playback.state.value.phoneTrack?.source == source) c.playback.stop()
    }

    /** "source falls back to all when it was the service signed out". */
    private fun filterBack(source: String) {
        if (c.library.filter.value == source) c.library.setFilter(Sources.ALL)
    }

    /** The service's synced songs and its <source>_library file go, and the library and playlists are read
     *  again. */
    private suspend fun forgetLibrary(source: String) {
        withContext(c.scopes.io) {
            c.engine.library.synced(source, emptyList())
            app.getSharedPreferences(source + "_library", 0).edit().clear().apply()
        }
        c.library.invalidate()
        c.playlists.reload()
    }
}
