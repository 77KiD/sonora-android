package org.sonora.personal.state.accounts

import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.DesktopLinkState
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.ServiceState
import org.sonora.personal.data.Sources
import org.sonora.personal.data.UiText
import org.sonora.personal.data.accounts.AccountDetails
import org.sonora.personal.data.accounts.DeezerProfile
import org.sonora.personal.data.accounts.SpotifyClientInfo
import org.sonora.personal.data.accounts.YouTubeIdentity
import org.sonora.personal.data.accounts.signIn
import org.sonora.personal.data.text

/** The servers and web services, in the desktop's order (MediaServer.KINDS). */
val SERVER_KINDS: List<String> = listOf(
    Sources.APPLEMUSIC, Sources.TIDAL, Sources.DEEZER, Sources.JELLYFIN, Sources.PLEX, Sources.SUBSONIC,
)

/** One entry of an account's action list (main-3 §1.7, §1.9, §1.10), with the words it is listed under. */
enum class ServiceAction(@StringRes val label: Int) {
    SpotifyDevices(R.string.spotify_devices),
    SyncSpotify(R.string.sync_library),
    SpotifyRelogin(R.string.spotify_relogin),
    SpotifySignOut(R.string.logout),
    SpotifySignIn(R.string.spotify_web_login),
    SpotifyClient(R.string.spotify_client),
    SyncYouTube(R.string.sync_library),
    ChooseYouTube(R.string.youtube_select_account),
    YouTubeSignOut(R.string.youtube_logout),
    Use(R.string.server_use),
    SyncServer(R.string.server_sync),
    Libraries(R.string.server_libraries),
    Players(R.string.remote_players),
    DeezerProfiles(R.string.deezer_profiles),
    ServerSignOut(R.string.server_logout),
}

/** A service's sync status line under the cards: the text kept in <source>_library / sync_status. */
@Immutable
data class SyncLine(val source: String, val status: String)

/** What the Streaming services page draws (accountsPage, main-3 §1.2). */
@Immutable
data class AccountsState(
    val filter: String = Sources.ALL,
    val services: Map<String, ServiceState> = emptyMap(),
    val details: AccountDetails = AccountDetails(),
    /** Sources being synced: the Spotify and YouTube Music lists leave out what cannot start meanwhile. */
    val busy: Set<String> = emptySet(),
    val syncLines: List<SyncLine> = emptyList(),
    /** The songs of the library whose source is "local". */
    val localSongs: Int = 0,
    val desktop: DesktopLinkState = DesktopLinkState(),
) {
    fun signedIn(source: String): Boolean = source == Sources.LOCAL || services[source]?.signedIn == true
}

/** The page's own reading of the accounts, which sync, sign-in and sign-out change behind it. */
@Immutable
private data class Extra(val details: AccountDetails, val busy: Set<String>, val lines: List<SyncLine>)

/** The Streaming services page and the action lists of its cards. */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountsViewModel(private val c: Container) : ViewModel() {
    private val signIn = c.signIn

    // What is read from the engine again whenever a service signs in or out, a sync starts or ends, or a part of
    // a sync writes its status: the profile's name, the servers' lines, the two sync status texts.
    private val extra = combine(c.accounts.services, c.sync.busy, c.sync.statusRevision) { _, busy, _ -> busy }
        .mapLatest { busy ->
            val lines = listOf(Sources.SPOTIFY, Sources.YOUTUBE).map { SyncLine(it, c.sync.status(it)) }
                .filter { it.status.isNotEmpty() }
            Extra(signIn.details(), busy, lines)
        }

    private val localSongs = c.library.all
        .map { all -> all.songs.count { it.source == Sources.LOCAL } }
        .distinctUntilChanged()

    val state: StateFlow<AccountsState> = combine(
        c.accounts.services, c.library.filter, extra, localSongs, c.desktop.link,
    ) { services, filter, extra, local, link ->
        AccountsState(filter, services, extra.details, extra.busy, extra.lines, local, link)
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        AccountsState(
            filter = c.library.filter.value,
            services = c.accounts.services.value,
            busy = c.sync.busy.value,
            desktop = c.desktop.link.value,
        ),
    )

    /** avatar(): the listener's picture, or null for the plain icon. */
    val picture: StateFlow<Bitmap?> get() = c.avatar.picture

    private val _identities = MutableStateFlow<List<YouTubeIdentity>?>(null)
    /** The accounts and channels to choose from once they were read; null while no list is to be shown. */
    val identities: StateFlow<List<YouTubeIdentity>?> = _identities.asStateFlow()

    private val _profiles = MutableStateFlow<List<DeezerProfile>?>(null)
    /** The Deezer family profiles to choose from once they were read; null while no list is to be shown. */
    val profiles: StateFlow<List<DeezerProfile>?> = _profiles.asStateFlow()

    /** spotifyActions(): each entry under its condition, read when the card is tapped. Empty = nothing can be
     *  done while the account is busy: the caller toasts the account's status instead ([spotifyStatus]). */
    fun spotifyActions(): List<ServiceAction> {
        val now = state.value
        val ready = c.accounts.signedIn(Sources.SPOTIFY)
        val accountBusy = c.accounts.services.value[Sources.SPOTIFY]?.busy == true
        val syncing = Sources.SPOTIFY in c.sync.busy.value
        val out = ArrayList<ServiceAction>()
        if (ready) {
            if (now.details.spotifyConnect) out.add(ServiceAction.SpotifyDevices)
            if (!syncing && !accountBusy) {
                out.add(ServiceAction.SyncSpotify)
                out.add(ServiceAction.SpotifyRelogin)
            }
            out.add(ServiceAction.SpotifySignOut)
        } else if (!accountBusy && now.details.spotifyClientSet) {
            out.add(ServiceAction.SpotifySignIn)
        }
        if (!accountBusy) out.add(ServiceAction.SpotifyClient)
        return out
    }

    /** toast(account.status): what the Spotify account says of itself while it is busy. */
    fun spotifyStatus() {
        c.accounts.services.value[Sources.SPOTIFY]?.status?.let { c.messages.toast(it) }
    }

    /** youtubeActions() while signed in: sync and choosing an account only while no sync of it runs. */
    fun youtubeActions(): List<ServiceAction> {
        val out = ArrayList<ServiceAction>()
        if (Sources.YOUTUBE !in c.sync.busy.value) {
            out.add(ServiceAction.SyncYouTube)
            out.add(ServiceAction.ChooseYouTube)
        }
        out.add(ServiceAction.YouTubeSignOut)
        return out
    }

    /** serverActions(kind) while signed in. Libraries are chosen on the listener's own servers only; only
     *  Jellyfin controls other players; only Deezer has family profiles. */
    fun serverActions(kind: String): List<ServiceAction> {
        val out = arrayListOf(ServiceAction.Use, ServiceAction.SyncServer)
        if (kind == Sources.JELLYFIN || kind == Sources.PLEX || kind == Sources.SUBSONIC) out.add(ServiceAction.Libraries)
        if (kind == Sources.JELLYFIN) out.add(ServiceAction.Players)
        if (kind == Sources.DEEZER) out.add(ServiceAction.DeezerProfiles)
        out.add(ServiceAction.ServerSignOut)
        return out
    }

    fun sync(source: String) = c.sync.sync(source)

    fun signInYouTube() = signIn.signInYouTube()

    fun signInWeb(kind: String) = signIn.signInWeb(kind)

    /** What a confirmed sign-out does, for the three kinds of account. */
    fun signOut(action: ServiceAction, kind: String) {
        when (action) {
            ServiceAction.SpotifySignOut -> signIn.signOutSpotify()
            ServiceAction.YouTubeSignOut -> signIn.signOutYouTube()
            ServiceAction.ServerSignOut -> signIn.signOutServer(kind)
            else -> {}
        }
    }

    /** selectYouTubeAccount() up to its list: the accounts are read while YouTube Music counts as busy, with
     *  "Loading" in the status line, which shows what stood there before once they came. */
    fun listYouTube() {
        if (Sources.YOUTUBE in c.sync.busy.value) return
        viewModelScope.launch {
            val loading = text(R.string.loading)
            val before = c.messages.notice.value
            val found = try {
                c.sync.busyWhile(Sources.YOUTUBE) {
                    c.messages.notice(loading)
                    signIn.youtubeIdentities()
                }
            } finally {
                if (c.messages.notice.value == loading) c.messages.notice(restored(before))
            }
            when (found) {
                is Outcome.Failed -> c.messages.toast(found.message)
                is Outcome.Done -> _identities.value = found.value
            }
        }
    }

    /** The line a sync laid over the status line is not put back once no sync runs: nothing would take it away. */
    private fun restored(before: UiText?): UiText? =
        if (before == text(R.string.syncing_library) && c.sync.busy.value.isEmpty()) null else before

    fun chooseYouTube(identity: YouTubeIdentity) {
        _identities.value = null
        signIn.chooseYouTube(identity)
    }

    fun closeIdentities() {
        _identities.value = null
    }

    /** deezerProfiles() up to its list: "Loading" in the status line while they are read, then a toast when
     *  the call failed or there is no other profile to go on as. */
    fun listDeezer() {
        viewModelScope.launch {
            val loading = text(R.string.loading)
            c.messages.notice(loading)
            val found = try {
                signIn.deezerProfiles()
            } finally {
                if (c.messages.notice.value == loading) c.messages.notice(null)
            }
            when {
                found is Outcome.Failed -> c.messages.toast(found.message)
                found is Outcome.Done && found.value.size < 2 -> c.messages.toast(R.string.deezer_profiles_none)
                found is Outcome.Done -> _profiles.value = found.value
            }
        }
    }

    /** Picking the profile the session is on already changes nothing. */
    fun chooseDeezer(profile: DeezerProfile) {
        _profiles.value = null
        if (!profile.current) signIn.switchDeezer(profile)
    }

    fun closeProfiles() {
        _profiles.value = null
    }

    fun copyDiagnostics() = signIn.copyDiagnostics()
}

/** The account menu (accountMenu, main-3 §1.1): which sources it lists and which of them is the filter. */
@Immutable
data class AccountMenuState(val filter: String = Sources.ALL, val sources: List<String> = listOf(Sources.ALL, Sources.LOCAL))

class AccountMenuViewModel(private val c: Container) : ViewModel() {
    val state: StateFlow<AccountMenuState> = combine(c.library.filter, c.accounts.services) { filter, services ->
        AccountMenuState(filter, sourcesOf(services))
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        AccountMenuState(c.library.filter.value, sourcesOf(c.accounts.services.value)),
    )

    /** A service that is signed out has no music to show, so it is not listed. YouTube Music comes before
     *  Spotify here; all music and the phone's own are always there. */
    private fun sourcesOf(services: Map<String, ServiceState>): List<String> {
        val out = arrayListOf(Sources.ALL)
        if (services[Sources.YOUTUBE]?.signedIn == true) out.add(Sources.YOUTUBE)
        if (services[Sources.SPOTIFY]?.signedIn == true) out.add(Sources.SPOTIFY)
        out.add(Sources.LOCAL)
        for (kind in SERVER_KINDS) if (services[kind]?.signedIn == true) out.add(kind)
        return out
    }
}

/** What Save in the Client ID dialog leads to. */
sealed interface ClientSave {
    /** The id is not one: the dialog stays open (the toast is shown). */
    data object Stay : ClientSave
    /** Nothing more to do: the dialog closes. */
    data object Close : ClientSave
    /** A Spotify account is signed in: the change signs it out, so it is asked first. */
    data class Confirm(val id: String) : ClientSave
}

/** The Spotify Client ID dialog (spotifyClient, main-3 §1.8). */
class SpotifyClientViewModel(private val c: Container) : ViewModel() {
    private val signIn = c.signIn

    /** The id and the note's three values, read once when the dialog opens. */
    val info: SpotifyClientInfo = signIn.spotifyClient()

    /** Save: trimmed and lower-cased; an empty id is allowed and removes the Client ID. */
    fun save(typed: String): ClientSave {
        val id = typed.trim { it <= ' ' }.lowercase(Locale.ROOT)
        if (id.isNotEmpty() && !signIn.validClient(id)) {
            c.messages.toast(R.string.spotify_client_invalid)
            return ClientSave.Stay
        }
        if (id == signIn.clientId()) return ClientSave.Close
        if (c.accounts.signedIn(Sources.SPOTIFY)) return ClientSave.Confirm(id)
        signIn.changeClient(id)
        return ClientSave.Close
    }

    /** The change itself, after the sign-out was confirmed. */
    fun change(id: String) = signIn.changeClient(id)
}
