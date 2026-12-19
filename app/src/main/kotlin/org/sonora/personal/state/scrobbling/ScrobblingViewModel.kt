package org.sonora.personal.state.scrobbling

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.scrobbling.ScrobbleLink
import org.sonora.personal.data.scrobbling.ScrobblingState
import org.sonora.personal.data.scrobbling.scrobbling

/** scrobbleDetail(service): what a service is about, said under its row and under its link form; none for
 *  Libre.fm and for an id nobody knows. */
@StringRes
fun scrobbleDetail(service: String): Int? = when (service) {
    "lastfm" -> R.string.scrobble_lastfm_detail
    "listenbrainz" -> R.string.scrobble_listenbrainz_detail
    "maloja" -> R.string.scrobble_maloja_detail
    "tealfm" -> R.string.scrobble_tealfm_detail
    else -> null
}

/** The keyboard a field of a link form asks for: plain text without suggestions, a hidden password, an address. */
enum class FieldKind { Plain, Password, Address }

/** One field of a link form: the name the value is sent under, its hint and its kind. */
@Immutable
data class ScrobbleField(val name: String, @StringRes val hint: Int, val kind: FieldKind)

/** The link form of a service (scrobbleConnect): its fields in order, how many of the first ones must be
 *  filled, and the key that opens the page where a key or a password is made (none when [signup] is null). */
@Immutable
data class ScrobbleFormSpec(
    val fields: List<ScrobbleField>,
    val needed: Int,
    @StringRes val asks: Int = 0,
    val signup: String? = null,
)

/** The fields each service asks for, as the native side reads them. Libre.fm asks for nothing: Connect goes
 *  straight to its approval page. */
fun scrobbleForm(service: String): ScrobbleFormSpec = when (service) {
    "lastfm" -> ScrobbleFormSpec(
        listOf(
            ScrobbleField("key", R.string.scrobble_api_key, FieldKind.Plain),
            ScrobbleField("secret", R.string.scrobble_secret, FieldKind.Password),
        ),
        needed = 2, asks = R.string.scrobble_request, signup = "https://www.last.fm/api/account/create",
    )
    "listenbrainz" -> ScrobbleFormSpec(
        listOf(
            ScrobbleField("token", R.string.scrobble_token, FieldKind.Password),
            ScrobbleField("server", R.string.scrobble_server_optional, FieldKind.Address),
        ),
        needed = 1, asks = R.string.scrobble_token_request, signup = "https://listenbrainz.org/settings/",
    )
    "maloja" -> ScrobbleFormSpec(
        listOf(
            ScrobbleField("server", R.string.scrobble_server_address, FieldKind.Address),
            ScrobbleField("key", R.string.scrobble_api_key, FieldKind.Password),
        ),
        needed = 2,
    )
    "tealfm" -> ScrobbleFormSpec(
        listOf(
            ScrobbleField("identifier", R.string.scrobble_handle, FieldKind.Plain),
            ScrobbleField("password", R.string.scrobble_app_password, FieldKind.Password),
        ),
        needed = 2, asks = R.string.scrobble_password_request, signup = "https://bsky.app/settings/app-passwords",
    )
    else -> ScrobbleFormSpec(emptyList(), needed = 0)
}

/** The open link form: for which service, and whether Connect is under way (the key is then off and reads
 *  "Connecting…"). */
@Immutable
data class ScrobbleForm(val service: String, val busy: Boolean = false)

/** The Scrobbling page (scrobblingPage, main-3 §1.4) and its link form (scrobbleConnect and scrobbleApproved,
 *  §1.5). One per opening of the page, which reads every service again, as each drawing of the old page did. */
class ScrobblingViewModel(c: Container) : ViewModel() {
    private val repository = c.scrobbling
    private val messages = c.messages

    val state: StateFlow<ScrobblingState> = repository.state

    private val _form = MutableStateFlow<ScrobbleForm?>(null)
    val form: StateFlow<ScrobbleForm?> = _form.asStateFlow()

    /** The old scrobbleFor / scrobbleTyped: the service being approved on its own page and what was typed for
     *  it, held until that page comes back and then dropped. Nothing typed is kept anywhere else. */
    private var approving: String? = null
    private var typed: Map<String, String>? = null

    init {
        repository.reread()
    }

    fun openForm(service: String) {
        _form.value = ScrobbleForm(service)
    }

    /** Cancel, back or a touch outside. A Connect under way goes on, as it did once the old dialog was gone. */
    fun closeForm() {
        _form.value = null
    }

    fun setEnabled(service: String, on: Boolean) = repository.setEnabled(service, on)

    fun setScrobbles(source: String, on: Boolean) = repository.setScrobbles(source, on)

    /** The Disconnect key of a linked service's dialog. */
    fun forget(service: String) = repository.forget(service)

    /** Connect, once every field that must be filled is: [values] are the trimmed fields by name, in the form's
     *  order. A failure leaves the form open with what was typed and says why in a toast. */
    fun connect(service: String, values: Map<String, String>) {
        _form.update { if (it?.service == service) it.copy(busy = true) else it }
        viewModelScope.launch {
            when (val link = repository.link(service, values)) {
                is ScrobbleLink.Failed -> {
                    _form.update { if (it?.service == service) it.copy(busy = false) else it }
                    messages.toast(link.message)
                }
                ScrobbleLink.Linked -> _form.update { if (it?.service == service) null else it }
                is ScrobbleLink.Approve -> {
                    _form.update { if (it?.service == service) null else it }
                    approving = service
                    typed = values
                    val token = repository.approve(service, link.step)
                    // scrobbleApproved: take and clear what was held; without a token the link was given up.
                    val held = approving
                    val heldTyped = typed
                    approving = null
                    typed = null
                    if (token == null || held == null || heldTyped == null) return@launch
                    repository.finish(held, heldTyped, token)
                }
            }
        }
    }
}
