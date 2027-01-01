package org.sonora.personal.data.official

import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.sonora.personal.data.Container
import org.sonorahq.sonora.core.Listener
import org.sonorahq.sonora.core.Playback
import org.sonorahq.sonora.core.PlayerNotice
import org.sonorahq.sonora.core.Problem
import org.sonorahq.sonora.core.Queue
import org.sonorahq.sonora.core.SessionNotice
import org.sonorahq.sonora.core.Sonora
import org.sonorahq.sonora.core.Together
import org.sonorahq.sonora.model.NativeHost

/** The official core (sonorahq/sonora-core's `mobile`), as the official phone apps link it: one object over the
 *  services, the player, the library and the downloads. The app still does its own work with its own code; this
 *  is the way in for what moves over to the core. */
interface OfficialCore {
    /** The commit of sonora-core the linked library was built from, "" when the app cannot say. */
    val revision: String

    /** The names of the services the core can sign in to. Starts the core the first time it is asked, and throws
     *  when the core cannot start on this phone: it needs Android 9 and an arm64 phone. */
    suspend fun services(): List<String>
}

val Container.officialCore: OfficialCore get() = single(OfficialCore::class) { LinkedOfficialCore(it) }

internal class LinkedOfficialCore(private val c: Container) : OfficialCore {
    override val revision: String by lazy {
        try {
            val data = c.app.packageManager.getApplicationInfo(c.app.packageName, PackageManager.GET_META_DATA).metaData
            data?.getString("org.sonora.core") ?: ""
        } catch (unknown: Exception) {
            ""
        }
    }

    // A start that failed is tried again the next time: lazy keeps nothing when its block throws.
    private val core: Sonora by lazy { start() }

    /** The core keeps what it writes in folders of its own, apart from the app's. Nothing starts it until it is
     *  asked for: attach points HOME, the XDG folders and TMPDIR of the whole process at those folders. */
    private fun start(): Sonora {
        // The bindings use what Android has from 9 on.
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) { "the official core needs Android 9 or later" }
        val files = File(c.app.filesDir, "core").apply { mkdirs() }
        val caches = File(c.app.cacheDir, "core").apply { mkdirs() }
        System.loadLibrary("sonora_core")
        NativeHost.attach(c.app, files.path, caches.path)
        return Sonora.start(File(caches, "core.log").path, files.path, Unheard)
    }

    override suspend fun services(): List<String> = withContext(Dispatchers.IO) { core.services().map { it.name } }
}

/** The core's player reports here. Nothing plays through the core yet, so nothing is done with what it says. */
private object Unheard : Listener {
    override fun playback(playback: Playback) = Unit
    override fun progress(positionMs: ULong, durationMs: ULong) = Unit
    override fun queue(queue: Queue) = Unit
    override fun problem(problem: Problem) = Unit
    override fun notice(notice: PlayerNotice) = Unit
    override fun session(together: Together) = Unit
    override fun sessionNotice(notice: SessionNotice) = Unit
    override fun sessionFollows(slug: String) = Unit
}
