package org.sonora.personal.data.language

import android.util.Log
import androidx.compose.runtime.Immutable
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sonora.personal.R
import org.sonora.personal.Updates
import org.sonora.personal.data.Container
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.text

/** A release of Sonora newer than this one (Updates.Release), with the names the offer shows. */
@Immutable
data class UpdateRelease(
    val version: String,
    val apk: String,
    val sha256: String,
    val size: Long,
    val build: Int,
    val notes: String,
    val preview: Boolean,
    /** Release.name(): the version, and the build for a test version. */
    val name: String,
    /** Release.key(): what tells this release from every other; kept when the listener puts it off. */
    val key: String,
    /** Updates.installedName: this app as it is named beside the release. */
    val installedName: String,
)

/** How far a download has come. [reported] is false until the first report, while the bar turns without a
 *  measure and the count is empty; [total] is 0 when the size is not known. */
@Immutable
data class UpdateDownload(val done: Long = 0L, val total: Long = 0L, val reported: Boolean = false)

/** The app's own updates (main-3 §1.18): the published release, the file "updates" (`checked`, `later`), and
 *  the download that hands the APK to the system's installer. */
interface UpdatesRepository {
    /** An automatic check is due: view/update_auto is on and the last good check is 24 hours away or more. */
    fun autoDue(): Boolean
    /** Updates.newer. Done(null) = this is the latest. A good answer, newer release or not, is stored as the time
     *  of the last check; a failure is not. Failed carries R.string.update_failed. */
    suspend fun newer(previews: Boolean): Outcome<UpdateRelease?>
    /** The listener put this release off with "Later": updates/later is its key, or its bare version. */
    fun putOff(release: UpdateRelease): Boolean
    /** "Later": updates/later = release.key. */
    fun later(release: UpdateRelease)
    /** The download that runs, null when none does or it was cancelled. */
    val download: StateFlow<UpdateDownload?>
    /** installUpdate's work, on the application's scope so that it outlives the dialog: the download with its
     *  progress, then Updates.install. A failure toasts R.string.update_download_failed unless it was cancelled. */
    fun install(release: UpdateRelease)
    /** The Cancel key: the download stops at its next read and says nothing; [download] is null at once. */
    fun cancel()
}

internal class EngineUpdatesRepository(private val c: Container) : UpdatesRepository {
    private val kept by lazy { c.app.getSharedPreferences("updates", 0) }
    private val downloading = MutableStateFlow<UpdateDownload?>(null)
    override val download: StateFlow<UpdateDownload?> = downloading.asStateFlow()

    /** The download the dialog shows: an older one that is still winding down after a Cancel reports nothing. */
    private var current: AtomicBoolean? = null

    /** Guards [current] and [downloading] together. A report comes on the download's thread and Cancel on the main
     *  one; without it a report that passed its test just before Cancel would bring the dialog back after Cancel
     *  closed it, where the old dialog, once dismissed, took no more reports. */
    private val lock = Any()

    override fun autoDue(): Boolean =
        c.settings.get(Prefs.UpdateAuto) && abs(System.currentTimeMillis() - kept.getLong("checked", 0L)) >= DAY

    override suspend fun newer(previews: Boolean): Outcome<UpdateRelease?> {
        val found = withContext(c.scopes.io) {
            try {
                val release = Updates.newer(c.app, previews)
                if (release == null) {
                    Log.i("Sonora", "update check: ${Updates.installed(c.app)} is the latest")
                    Outcome.Done(null)
                } else {
                    val shown = release.toModel()
                    Log.i("Sonora", "update check: ${shown.name} is published, this is ${shown.installedName}")
                    Outcome.Done(shown)
                }
            } catch (e: Exception) {
                Log.w("Sonora", "update check failed: $e")
                Outcome.Failed(text(R.string.update_failed))
            }
        }
        // Written once the answer is back with a window to take it, as the old code did it on the main thread.
        if (found is Outcome.Done) kept.edit().putLong("checked", System.currentTimeMillis()).apply()
        return found
    }

    override fun putOff(release: UpdateRelease): Boolean {
        val later = kept.getString("later", "").orEmpty()
        return release.key == later || release.version == later
    }

    override fun later(release: UpdateRelease) {
        kept.edit().putString("later", release.key).apply()
    }

    override fun install(release: UpdateRelease) {
        val cancelled = AtomicBoolean()
        synchronized(lock) {
            current = cancelled
            downloading.value = UpdateDownload()
        }
        c.scopes.app.launch {
            try {
                val apk = withContext(c.scopes.io) {
                    Updates.download(c.app, release.toEngine(), { done, total ->
                        synchronized(lock) {
                            if (current === cancelled && !cancelled.get()) downloading.value = UpdateDownload(done, total, true)
                        }
                    }, cancelled)
                }
                finished(cancelled)
                // The system's installer asks the listener before it installs; what comes of it reaches UpdateReceiver.
                withContext(c.scopes.io) { Updates.install(c.app, apk) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Sonora", "update not downloaded: $e")
                finished(cancelled)
                if (!cancelled.get()) c.messages.toast(R.string.update_download_failed)
            }
        }
    }

    override fun cancel() {
        synchronized(lock) {
            current?.set(true)
            current = null
            downloading.value = null
        }
    }

    /** The download [cancelled] belongs to has ended: its dialog goes, unless a Cancel already took it away. */
    private fun finished(cancelled: AtomicBoolean) {
        synchronized(lock) {
            if (current !== cancelled) return
            current = null
            downloading.value = null
        }
    }

    private fun Updates.Release.toModel() = UpdateRelease(
        version = version, apk = apk, sha256 = sha256, size = size, build = build, notes = notes, preview = preview,
        name = name(), key = key(), installedName = Updates.installedName(c.app, this),
    )

    private fun UpdateRelease.toEngine() = Updates.Release(version, apk, sha256, size, build, notes, preview)

    private companion object {
        const val DAY = 24 * 3600 * 1000L
    }
}

val Container.updates: UpdatesRepository
    get() = single(UpdatesRepository::class) { EngineUpdatesRepository(it) }
