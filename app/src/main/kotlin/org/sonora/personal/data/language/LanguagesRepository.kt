package org.sonora.personal.data.language

import android.util.Log
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.withContext
import org.sonora.personal.Languages
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.text

/** A language pack on the phone: its tag and the name it is listed by. */
@Immutable
data class InstalledPack(val tag: String, val name: String)

/** A language pack as the index on GitHub lists it (Languages.Pack). */
@Immutable
data class PublishedPack(val tag: String, val name: String, val file: String, val sha256: String, val size: Int)

/** How a published pack stands against the phone's copy. */
enum class PackStanding {
    /** Not on the phone. */
    Missing,
    /** On the phone, with the checksum GitHub lists. */
    Current,
    /** On the phone, but GitHub lists another checksum: a newer version is published. */
    Outdated,
}

/** The language packs a listener downloads from GitHub (main-3 §1.17): what is installed, what is published,
 *  installing and removing. After an install or a removal the shared texts are told, so that every screen reads
 *  its words again. */
interface LanguagesRepository {
    /** Languages.installed: the packs on the phone, in name order. */
    fun installed(): List<InstalledPack>
    /** Languages.available: the index published on GitHub. Failed carries R.string.language_list_failed. */
    suspend fun available(): Outcome<List<PublishedPack>>
    /** Languages.isInstalled and Languages.installedSha, compared ignoring case. */
    fun standing(pack: PublishedPack): PackStanding
    /** Languages.install, then StringsRepository.packsChanged(). Failed carries R.string.language_install_failed. */
    suspend fun install(pack: PublishedPack): Outcome<Unit>
    /** Languages.remove, then StringsRepository.packsChanged(). */
    fun remove(tag: String)
    /** The pack the languages asked for resolve to, the one whose words are on screen; null when the language on
     *  screen is one Sonora carries itself (Languages.tagFor(Languages.wanted(...))). */
    fun onScreen(): String?
}

internal class EngineLanguagesRepository(private val c: Container) : LanguagesRepository {
    override fun installed(): List<InstalledPack> =
        Languages.installed(c.app).map { InstalledPack(it[0], it[1]) }

    override suspend fun available(): Outcome<List<PublishedPack>> = withContext(c.scopes.io) {
        try {
            Outcome.Done(Languages.available().map { PublishedPack(it.tag, it.name, it.file, it.sha256, it.size) })
        } catch (e: Exception) {
            Log.w("Sonora", "language list failed: $e")
            Outcome.Failed(text(R.string.language_list_failed))
        }
    }

    override fun standing(pack: PublishedPack): PackStanding = when {
        !Languages.isInstalled(c.app, pack.tag) -> PackStanding.Missing
        pack.sha256.equals(Languages.installedSha(c.app, pack.tag), ignoreCase = true) -> PackStanding.Current
        else -> PackStanding.Outdated
    }

    override suspend fun install(pack: PublishedPack): Outcome<Unit> {
        val done = withContext(c.scopes.io) {
            try {
                Languages.install(c.app, Languages.Pack(pack.tag, pack.name, pack.file, pack.sha256, pack.size))
                true
            } catch (e: Exception) {
                Log.w("Sonora", "language pack ${pack.tag} failed: $e")
                false
            }
        }
        if (!done) return Outcome.Failed(text(R.string.language_install_failed))
        c.strings.packsChanged()
        return Outcome.Done(Unit)
    }

    override fun remove(tag: String) {
        Languages.remove(c.app, tag)
        c.strings.packsChanged()
    }

    override fun onScreen(): String? {
        // The window's own configuration, as the old code read it: below Android 13 it carries the language
        // chosen in the app, which the application's configuration does not.
        val now = c.platform.withActivity { it.resources.configuration } ?: c.app.resources.configuration
        return Languages.tagFor(c.app, Languages.wanted(c.app, now))
    }
}

val Container.languages: LanguagesRepository
    get() = single(LanguagesRepository::class) { EngineLanguagesRepository(it) }
