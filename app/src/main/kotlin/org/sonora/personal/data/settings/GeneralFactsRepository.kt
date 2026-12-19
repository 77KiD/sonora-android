package org.sonora.personal.data.settings

import android.Manifest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sonora.personal.R
import org.sonora.personal.Scrobbler
import org.sonora.personal.SyncDiagnostics
import org.sonora.personal.data.Container
import org.sonora.personal.data.PermissionAnswer
import org.sonora.personal.data.Prefs

/** The engine's answers the General tab shows beside its rows, and the two things it does there that need the
 *  engine or the platform: copying the sync diagnostics and asking for the microphone. */
interface GeneralFactsRepository {
    /** The scrobbling services that are linked (Scrobbler.linked), in Scrobbler.SERVICES order. */
    suspend fun linkedScrobblers(): List<String>

    /** SyncDiagnostics.copy: the report goes to the clipboard and the engine shows its own toast. */
    fun copyDiagnostics()

    /** Whether RECORD_AUDIO is granted, as last looked at by [checkMicrophone] or after an answer. */
    val microphone: StateFlow<Boolean>

    /** True while the system's microphone question is on screen. */
    val askingMicrophone: StateFlow<Boolean>

    /** Looks again whether RECORD_AUDIO is granted: it may have been taken away in the phone's settings. */
    fun checkMicrophone()

    /** setWaveLive(on), main-4 §1.13.6 and the MICROPHONE answer of main-5 §4.7. */
    fun setWaveLive(on: Boolean)
}

val Container.generalFacts: GeneralFactsRepository
    get() = single(GeneralFactsRepository::class) { EngineGeneralFactsRepository(it) }

internal class EngineGeneralFactsRepository(private val c: Container) : GeneralFactsRepository {
    private val _microphone = MutableStateFlow(granted())
    override val microphone: StateFlow<Boolean> = _microphone.asStateFlow()

    private val _asking = MutableStateFlow(false)
    override val askingMicrophone: StateFlow<Boolean> = _asking.asStateFlow()

    override suspend fun linkedScrobblers(): List<String> = withContext(c.scopes.io) {
        // Each account is read from the scrobbling store the first time it is asked for.
        Scrobbler.SERVICES.filter { Scrobbler.linked(c.app, it) }
    }

    override fun copyDiagnostics() {
        SyncDiagnostics.copy(c.app)
    }

    override fun checkMicrophone() {
        _microphone.value = granted()
    }

    override fun setWaveLive(on: Boolean) {
        if (on && !granted()) {
            // Nothing is stored until Android has answered; a second tap while it asks waits for that answer.
            if (_asking.value) return
            _asking.value = true
            // The answer is stored even when the settings page was left meanwhile, as the activity's
            // onRequestPermissionsResult stored it.
            c.scopes.app.launch {
                try {
                    val answer = c.platform.request(Manifest.permission.RECORD_AUDIO)
                    // With no answer at all the old onRequestPermissionsResult never ran: nothing is stored or said.
                    // A question broken off stored false, as a refusal did.
                    if (answer != PermissionAnswer.Unanswered) {
                        val allowed = answer == PermissionAnswer.Granted
                        c.settings.set(Prefs.WaveLive, allowed)
                        if (!allowed) c.messages.toast(R.string.wave_live_denied)
                    }
                } finally {
                    _microphone.value = granted()
                    _asking.value = false
                }
            }
            return
        }
        c.settings.set(Prefs.WaveLive, on)
        _microphone.value = granted()
    }

    private fun granted(): Boolean = c.platform.granted(Manifest.permission.RECORD_AUDIO)
}
