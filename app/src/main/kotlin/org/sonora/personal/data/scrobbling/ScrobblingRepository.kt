package org.sonora.personal.data.scrobbling

import android.app.Activity
import android.content.Intent
import android.util.Log
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.sonora.personal.MediaServer
import org.sonora.personal.R
import org.sonora.personal.ScrobbleLoginActivity
import org.sonora.personal.Scrobbler
import org.sonora.personal.SyncDiagnostics
import org.sonora.personal.data.Container
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.SCROBBLE_SERVICES
import org.sonora.personal.data.Sources
import org.sonora.personal.data.UiText
import org.sonora.personal.data.scrobbleName
import org.sonora.personal.data.text

/** One service a play can be reported to, as Scrobbler knows it now. */
@Immutable
data class ScrobbleAccount(
    val service: String,
    val linked: Boolean,         // Scrobbler.linked
    val name: String,            // Scrobbler.name: the user name or the server; "" when the account has none
    val keyRefused: Boolean,     // Scrobbler.keyRefused
    val enabled: Boolean,        // Scrobbler.enabled: the switch of a linked service
)

/** A signed-in streaming source and whether its plays are reported (Scrobbler.scrobbles). */
@Immutable
data class ScrobbleSource(val source: String, val scrobbles: Boolean)

/** What the Scrobbling page draws. `loaded` turns true after the first reading. */
@Immutable
data class ScrobblingState(
    val loaded: Boolean = false,
    val services: List<ScrobbleAccount> = emptyList(),   // in Scrobbler.SERVICES order
    val sources: List<ScrobbleSource> = emptyList(),     // youtube, spotify, then MediaServer.KINDS; signed-in ones only
)

/** The page a service asks the listener to approve the link on (Last.fm, Libre.fm). */
@Immutable
data class ScrobbleStep(val url: String, val callback: String)

/** How a press of Connect ended. */
sealed interface ScrobbleLink {
    /** The service is linked now (ListenBrainz, Maloja, teal.fm). */
    data object Linked : ScrobbleLink
    /** The service wants its approval page first; the account is made by [ScrobblingRepository.finish]. */
    data class Approve(val step: ScrobbleStep) : ScrobbleLink
    data class Failed(val message: UiText) : ScrobbleLink
}

/** The services plays are reported to, over Scrobbler and its preferences file "scrobbling" (main-3 §1.4, §1.5).
 *  What is typed into a link form is handed over as a map in the order of the form's fields and is not kept. */
interface ScrobblingRepository {
    val state: StateFlow<ScrobblingState>
    /** Reads every service and source again, on IO: what scrobblingPage read each time it drew. */
    fun reread()
    /** Scrobbler.setEnabled: pauses or resumes a linked service. */
    fun setEnabled(service: String, on: Boolean)
    /** Scrobbler.setScrobbles: whether a source's plays are reported. */
    fun setScrobbles(source: String, on: Boolean)
    /** Scrobbler.forget: unlinks the service, then reads again. */
    fun forget(service: String)
    /** Connect: Scrobbler.begin for Last.fm and Libre.fm, Scrobbler.connect for the others. The work runs on the
     *  application scope, so a link that went through is kept and shown even when the caller has gone. A failure
     *  is toasted here, whether the page is still there or not. */
    suspend fun link(service: String, typed: Map<String, String>): ScrobbleLink
    /** Opens ScrobbleLoginActivity for the step and waits for it. The token it came back with, or null when the
     *  page was left without one. */
    suspend fun approve(service: String, step: ScrobbleStep): String?
    /** scrobbleApproved's work: Scrobbler.finish trades the token for the account. A failure is toasted here,
     *  whether the page is still there or not, as the old activity toasted it; then everything is read again. */
    suspend fun finish(service: String, typed: Map<String, String>, token: String): Outcome<Unit>
}

internal class EngineScrobblingRepository(private val c: Container) : ScrobblingRepository {
    private val shown = MutableStateFlow(ScrobblingState())
    override val state: StateFlow<ScrobblingState> = shown.asStateFlow()

    /** The reading under way; a newer one supersedes it. */
    private var reading: Job? = null

    override fun reread() {
        reading?.cancel()
        reading = c.scopes.app.launch {
            val read = withContext(c.scopes.io) { read() }
            shown.value = read
        }
    }

    private fun read(): ScrobblingState {
        val app = c.app
        val services = SCROBBLE_SERVICES.map { service ->
            ScrobbleAccount(
                service = service,
                linked = Scrobbler.linked(app, service),
                name = Scrobbler.name(app, service),
                keyRefused = Scrobbler.keyRefused(app, service),
                enabled = Scrobbler.enabled(app, service),
            )
        }
        // Local music has no row: only a streaming service can report its own plays as well.
        val sources = (listOf(Sources.YOUTUBE, Sources.SPOTIFY) + MediaServer.KINDS)
            .filter { c.accounts.signedIn(it) }
            .map { ScrobbleSource(it, Scrobbler.scrobbles(app, it)) }
        return ScrobblingState(loaded = true, services = services, sources = sources)
    }

    override fun setEnabled(service: String, on: Boolean) {
        Scrobbler.setEnabled(c.app, service, on)
        shown.update { now ->
            now.copy(services = now.services.map { if (it.service == service) it.copy(enabled = on) else it })
        }
        // A reading under way may have read the switch before this change and would turn it back when it lands.
        if (reading?.isActive == true) reread()
    }

    override fun setScrobbles(source: String, on: Boolean) {
        Scrobbler.setScrobbles(c.app, source, on)
        shown.update { now ->
            now.copy(sources = now.sources.map { if (it.source == source) it.copy(scrobbles = on) else it })
        }
        if (reading?.isActive == true) reread()
    }

    override fun forget(service: String) {
        Scrobbler.forget(c.app, service)
        reread()
    }

    override suspend fun link(service: String, typed: Map<String, String>): ScrobbleLink =
        c.scopes.app.async {
            val approved = service == "lastfm" || service == "librefm"
            try {
                val step = withContext(c.scopes.io) {
                    if (approved) {
                        Scrobbler.begin(service, json(typed))
                    } else {
                        Scrobbler.connect(c.app, service, json(typed))
                        null
                    }
                }
                if (step != null) {
                    ScrobbleLink.Approve(ScrobbleStep(step.optString("url"), step.optString("callback")))
                } else {
                    reread()
                    ScrobbleLink.Linked
                }
            } catch (e: Exception) {
                val failure = SyncDiagnostics.code(e)
                Log.w("Sonora", "scrobble $service link failed: $failure")
                // Toasted here, as the old activity toasted it whatever page was open by then.
                val message = refusal(failure)
                c.messages.toast(message)
                ScrobbleLink.Failed(message)
            }
        }.await()

    override suspend fun approve(service: String, step: ScrobbleStep): String? {
        val intent = Intent(c.app, ScrobbleLoginActivity::class.java)
            .putExtra(ScrobbleLoginActivity.URL, step.url)
            .putExtra(ScrobbleLoginActivity.CALLBACK, step.callback)
            .putExtra(ScrobbleLoginActivity.TITLE, c.strings.string(R.string.scrobble_title, scrobbleName(service)))
        val result = c.platform.forResult(intent) ?: return null
        if (result.resultCode != Activity.RESULT_OK) return null
        return result.data?.getStringExtra(ScrobbleLoginActivity.TOKEN)
    }

    override suspend fun finish(service: String, typed: Map<String, String>, token: String): Outcome<Unit> =
        c.scopes.app.async {
            val outcome: Outcome<Unit> = try {
                withContext(c.scopes.io) { Scrobbler.finish(c.app, service, json(typed), token) }
                Outcome.Done(Unit)
            } catch (e: Exception) {
                val failure = SyncDiagnostics.code(e)
                Log.w("Sonora", "scrobble $service link failed: $failure")
                Outcome.Failed(refusal(failure))
            }
            if (outcome is Outcome.Failed) c.messages.toast(outcome.message)
            // Read again whatever came of it, as the old page and General settings were drawn again.
            reread()
            outcome
        }.await()

    /** The form's fields under the names the native side reads them by, in the form's order. */
    private fun json(typed: Map<String, String>): JSONObject {
        val out = JSONObject()
        for ((name, value) in typed) out.put(name, value)
        return out
    }

    /** The toast of a failed link: a refused key is said as such, anything else as a plain failure. */
    private fun refusal(code: String): UiText =
        text(if (code == "scrobble_key_refused") R.string.scrobble_key_refused else R.string.scrobble_failed)
}

/** One per process. */
val Container.scrobbling: ScrobblingRepository
    get() = single(ScrobblingRepository::class) { EngineScrobblingRepository(it) }
