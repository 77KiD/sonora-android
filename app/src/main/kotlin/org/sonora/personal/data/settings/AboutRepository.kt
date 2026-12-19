package org.sonora.personal.data.settings

import org.sonora.personal.data.Container

/** What the About part of General settings says of the installed app. */
interface AboutRepository {
    /** The installed versionName, "" when the package manager cannot say. */
    fun version(): String
}

val Container.about: AboutRepository get() = single(AboutRepository::class) { PackageAboutRepository(it) }

internal class PackageAboutRepository(private val c: Container) : AboutRepository {
    // The version cannot change while the process lives: an update replaces the process with it.
    private val installed: String by lazy {
        try {
            c.app.packageManager.getPackageInfo(c.app.packageName, 0).versionName ?: ""
        } catch (unknown: Exception) {
            ""
        }
    }

    override fun version(): String = installed
}
