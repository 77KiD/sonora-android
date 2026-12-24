package org.sonora.personal.state.servers

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.servers.PlexServer
import org.sonora.personal.data.servers.ServerLibrary
import org.sonora.personal.data.servers.serverLogin
import org.sonora.personal.data.text

/** The address / account / password form of a server (serverLogin, main-4 §1.3). [busy] = Connect was pressed
 *  and the server has not answered yet: the key is off and reads "Connecting…". [done] = the server took the
 *  account and the form goes away. */
@Immutable
data class ServerFormState(val busy: Boolean = false, val done: Boolean = false)

/** The server form of one kind. One per opening of the form. */
class ServerFormViewModel(c: Container, val kind: String) : ViewModel() {
    private val repository = c.serverLogin
    private val messages = c.messages

    private val _state = MutableStateFlow(ServerFormState())
    val state: StateFlow<ServerFormState> = _state.asStateFlow()

    @StringRes val title: Int = repository.label(kind)
    val plex: Boolean = kind == "plex"

    /** Connect: [address] as typed (it is trimmed here), [user] and [password] as typed. A missing address or
     *  password is said in a toast and nothing else happens; Jellyfin takes an empty password. */
    fun connect(address: String, user: String, password: String) {
        if (_state.value.busy) return
        // Trimmed as String.trim trimmed it, so the address kept is the one the old form kept.
        val where = address.trim { it <= ' ' }
        if (where.isEmpty() || (password.isEmpty() && kind != "jellyfin")) {
            messages.toast(R.string.server_missing)
            return
        }
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            // The repository has said why in a toast when it failed; the form takes Connect back.
            when (repository.connect(kind, where, user, password)) {
                is Outcome.Done -> _state.update { it.copy(busy = false, done = true) }
                is Outcome.Failed -> _state.update { it.copy(busy = false) }
            }
        }
    }
}

/** The Plex sign-in at plex.tv (plexLogin, main-4 §1.4). */
@Immutable
sealed interface PlexLoginState {
    /** Asking plex.tv for a code ([link] == null), then waiting for the approval in the browser. */
    data class Waiting(val link: String? = null) : PlexLoginState
    /** The account has more than one server: the listener picks one. */
    data class Pick(val servers: List<PlexServer>) : PlexLoginState
    /** The sign-in dialog goes away: it failed (said in a toast), found nothing, or a server is being used. */
    data object Done : PlexLoginState
}

/** One per opening of the Plex sign-in. The wait at plex.tv is a coroutine of this ViewModel, so it stops when
 *  the dialog is put away and the ViewModel with it (the old thread sonora-plex-sign-in and its flag). */
class PlexLoginViewModel(c: Container) : ViewModel() {
    private val repository = c.serverLogin
    private val messages = c.messages

    private val _state = MutableStateFlow<PlexLoginState>(PlexLoginState.Waiting())
    val state: StateFlow<PlexLoginState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val found = repository.plexSignIn { link ->
                _state.update { if (it is PlexLoginState.Waiting) PlexLoginState.Waiting(link) else it }
            }
            val servers = when (found) {
                is Outcome.Failed -> {
                    finish()
                    messages.toast(found.message)
                    return@launch
                }
                is Outcome.Done -> found.value
            }
            when (servers.size) {
                0 -> {
                    finish()
                    messages.toast(R.string.plex_no_server)
                }
                1 -> {
                    finish()
                    repository.plexUse(servers[0])
                }
                else -> _state.value = PlexLoginState.Pick(servers)
            }
        }
    }

    /** A server of the list was picked; the list closes. */
    fun use(server: PlexServer) {
        finish()
        repository.plexUse(server)
    }

    private fun finish() {
        _state.value = PlexLoginState.Done
    }
}

/** The Tidal device code (tidalLogin, main-4 §1.5). [code] is null until Tidal gave one; [done] = the dialog
 *  goes away (signed in, or failed and said in a toast). */
@Immutable
data class TidalLoginState(val code: String? = null, val link: String? = null, val done: Boolean = false)

/** One per opening of the Tidal sign-in. The wait for the approval is a coroutine of this ViewModel, so it stops
 *  when the dialog is put away (the old thread sonora-tidal-sign-in and its flag). */
class TidalLoginViewModel(c: Container) : ViewModel() {
    private val repository = c.serverLogin
    private val messages = c.messages

    private val _state = MutableStateFlow(TidalLoginState())
    val state: StateFlow<TidalLoginState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val outcome = repository.tidalSignIn { got ->
                _state.update { it.copy(code = got.code, link = got.link) }
            }
            _state.update { it.copy(done = true) }
            // On success the repository has told the accounts and started the read of Tidal.
            if (outcome is Outcome.Failed) messages.toast(outcome.message)
        }
    }
}

/** The "Choose music libraries" dialog (chooseLibraries, main-4 §1.2). [libraries] is null while the server is
 *  asked; [done] = there is nothing to show (the server could not be asked, said in a toast). */
@Immutable
data class LibrariesState(val libraries: List<ServerLibrary>? = null, val done: Boolean = false)

/** One per opening of the dialog: asks the server once, with "Loading…" in the status line meanwhile. */
class ChooseLibrariesViewModel(c: Container, val kind: String) : ViewModel() {
    private val repository = c.serverLogin
    private val messages = c.messages

    private val _state = MutableStateFlow(LibrariesState())
    val state: StateFlow<LibrariesState> = _state.asStateFlow()

    private val loading = text(R.string.loading)

    init {
        messages.notice(loading)
        viewModelScope.launch {
            val found = try {
                repository.libraries(kind)
            } catch (e: CancellationException) {
                // Put away before the answer: the status line is cleared only when it still says "Loading…".
                if (messages.notice.value == loading) messages.notice(null)
                throw e
            }
            messages.notice(null)
            if (found.isNullOrEmpty()) {
                _state.value = LibrariesState(done = true)
                messages.toast(R.string.server_failed)
                return@launch
            }
            _state.value = LibrariesState(libraries = found)
        }
    }

    /** Save with the ticked rows (indexes into the list). None ticked is refused in a toast; every one ticked is
     *  stored as an empty list, which means every library. */
    fun save(ticked: Set<Int>) {
        val all = _state.value.libraries ?: return
        val picked = all.indices.filter { it in ticked }.map { all[it].id }
        if (picked.isEmpty()) {
            messages.toast(R.string.server_libraries_none)
            return
        }
        repository.choose(kind, if (picked.size == all.size) emptyList() else picked)
    }
}
