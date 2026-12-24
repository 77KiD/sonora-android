package org.sonora.personal

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.TreeSet
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

/**
 * Whether a newer Sonora has been published, and getting it. A release is published in the public repository
 * beside the language packs: the APK as a GitHub release there, and app/latest.json, which names its version,
 * where the APK is, its checksum and what is new in it (`scripts/publish-release.py` writes both). A version
 * handed out for testing before it is released is named the same way in app/preview.json, and only a listener
 * who asked for those is offered it.
 *
 * The APK is downloaded, checked against that checksum and handed to the system's installer, which asks the
 * listener before it installs anything. It is signed with the same key as this app, or the system refuses it.
 */
object Updates {
    /** The public repository releases are published in. */
    private const val PUBLISHED = "77KiD/sonora-android-languages"
    const val SOURCE = "https://raw.githubusercontent.com/$PUBLISHED/main/app/latest.json"
    const val PREVIEW = "https://raw.githubusercontent.com/$PUBLISHED/main/app/preview.json"

    /** An APK is only ever taken from that repository's own releases. */
    private const val DOWNLOADS = "https://github.com/$PUBLISHED/releases/download/"
    private const val LARGEST = 300 * 1024 * 1024

    /**
     * A release as app/latest.json names it. `build` counts the commits it was built from, which tells two
     * builds of one version apart, and is 0 where a release does not say; `notes` is what is new, a line each.
     */
    class Release(
        @JvmField val version: String,
        @JvmField val apk: String,
        @JvmField val sha256: String,
        @JvmField val size: Long,
        @JvmField val build: Int,
        @JvmField val notes: String,
        @JvmField val preview: Boolean,
    ) {
        /** The release as it is named to the listener: a test version by its build too, since several share a version. */
        fun name(): String = if (preview && build > 0) "$version ($build)" else version

        /** What tells this release from every other, to remember one the listener put off. */
        fun key(): String = "$version+$build" + if (preview) "p" else ""
    }

    /** What a download has come to; `total` is 0 when the size is not known. */
    fun interface Progress {
        fun at(done: Long, total: Long)
    }

    /** This app's version as a release is named: 0.9.7, without the build's own ending. */
    @JvmStatic
    fun installed(context: Context): String = try {
        val name = context.packageManager.getPackageInfo(context.packageName, 0).versionName!!
        val cut = name.indexOf('-')
        if (cut < 0) name else name.substring(0, cut)
    } catch (e: Exception) {
        ""
    }

    /** The commits this app was built from, as app/build.gradle counted them, or 0 for a build that does not say. */
    @JvmStatic
    fun build(context: Context): Int = try {
        val data = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA).metaData
        data?.getInt("org.sonora.build", 0) ?: 0
    } catch (e: Exception) {
        0
    }

    /** This app as it is named beside a release: by its build too when the release is a test version. */
    @JvmStatic
    fun installedName(context: Context, beside: Release): String {
        val build = build(context)
        return if (beside.preview && build > 0) "${installed(context)} ($build)" else installed(context)
    }

    /** Whether version `a` comes after `b`, figure by figure. */
    @JvmStatic
    fun after(a: String, b: String): Boolean {
        // Split as Java's String.split does: what is empty at the end is not counted.
        val x = Pattern.compile("\\.").split(a)
        val y = Pattern.compile("\\.").split(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = figure(x, i)
            val q = figure(y, i)
            if (p != q) return p > q
        }
        return false
    }

    private fun figure(parts: Array<String>, at: Int): Int {
        if (at >= parts.size) return 0
        return try {
            parts[at].replace(Regex("[^0-9].*\$"), "").toInt()
        } catch (e: NumberFormatException) {
            0
        }
    }

    /**
     * Whether a release of `version` and `build` is further on than one of `than` and `thanBuild`: a later version
     * is, and so is a later build of the same version where both say what they were built from.
     */
    @JvmStatic
    fun ahead(version: String, build: Int, than: String, thanBuild: Int): Boolean {
        if (after(version, than)) return true
        return !after(than, version) && build > 0 && thanBuild > 0 && build > thanBuild
    }

    /**
     * The release published when it is newer than this app, or null. With `previews` a test version is offered
     * too, when it is further on than the release. Not for the main thread.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun newer(context: Context, previews: Boolean): Release? {
        var release = read(SOURCE, false)
        if (previews) {
            try {
                val test = read(PREVIEW, true)
                if (ahead(test.version, test.build, release.version, release.build)) release = test
            } catch (e: Exception) {
                Log.i("Sonora", "update check: no test version is published ($e)")
            }
        }
        return if (ahead(release.version, release.build, installed(context), build(context))) release else null
    }

    @Throws(Exception::class)
    private fun read(url: String, preview: Boolean): Release = parse(String(fetch(url, 64 * 1024), StandardCharsets.UTF_8), preview)

    /**
     * The release a published file names. One that names no version, or an APK from anywhere but that repository's
     * own releases, or no checksum, is refused: nothing else decides where an update is downloaded from.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun parse(text: String, preview: Boolean): Release {
        val found = JSONObject(text)
        val release = Release(
            found.getString("version"), found.getString("apk"), found.getString("sha256"), found.optLong("size"),
            maxOf(0, found.optInt("build")), notes(found), preview,
        )
        if (!release.version.matches(Regex("[0-9]+(\\.[0-9]+){1,3}")) || !release.apk.startsWith(DOWNLOADS) ||
            !release.sha256.matches(Regex("[0-9a-fA-F]{64}"))
        ) {
            throw IOException("not_a_release")
        }
        return release
    }

    /** What a release says is new: a list of lines, or one text. Kept short, as it is shown in a small window. */
    private fun notes(found: JSONObject): String {
        val out = StringBuilder()
        val lines = found.optJSONArray("notes")
        if (lines == null) {
            // Trimmed as Java's String.trim does, here and below: of what is at or under a space.
            val text = found.optString("notes").trim { it <= ' ' }
            return if (text.length > 1500) text.substring(0, 1500) + "…" else text
        }
        for (i in 0 until minOf(lines.length(), 20)) {
            val line = lines.optString(i).trim { it <= ' ' }
            if (line.isEmpty()) continue
            out.append(if (out.isNotEmpty()) "\n" else "").append("• ").append(if (line.length > 160) line.substring(0, 160) + "…" else line)
        }
        return out.toString()
    }

    /**
     * Downloads a release's APK and checks it is the file app/latest.json names, telling `progress` how far it
     * has come about four times a second. It stops with "cancelled" once `cancelled` is set. Not for the main thread.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun download(context: Context, release: Release, progress: Progress?, cancelled: AtomicBoolean?): File {
        val folder = File(context.cacheDir, "update")
        folder.mkdirs()
        folder.listFiles()?.forEach { it.delete() }
        val apk = File(folder, "sonora-${release.version}.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val connection = URL(release.apk).openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        try {
            val code = connection.responseCode
            if (code != 200) throw IOException("HTTP $code")
            val whole = if (release.size > 0) release.size else maxOf(0L, connection.contentLengthLong)
            var told = 0L
            connection.inputStream.use { input ->
                FileOutputStream(apk).use { out ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        val n = input.read(buffer)
                        if (n == -1) break
                        if (cancelled != null && cancelled.get()) throw IOException("cancelled")
                        total += n
                        if (total > LARGEST) throw IOException("too_large")
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                        val now = SystemClock.elapsedRealtime()
                        if (progress != null && now - told >= 250) {
                            told = now
                            progress.at(total, whole)
                        }
                    }
                }
            }
            progress?.at(total, whole)
        } catch (e: Exception) {
            apk.delete()
            throw e
        } finally {
            connection.disconnect()
        }
        if (!hex(digest.digest()).equals(release.sha256, ignoreCase = true) || (release.size > 0 && total != release.size)) {
            apk.delete()
            throw IOException("checksum")
        }
        Log.i("Sonora", "update ${release.version} downloaded, $total bytes, checksum as published")
        try {
            signed(context, apk)
        } catch (e: IOException) {
            apk.delete()
            throw e
        }
        return apk
    }

    /**
     * Refuses an APK that is not this app, is older than it, or is signed with another key. The checksum above comes
     * from the same place as the APK, so whoever could change one could change the other; the signing key is kept
     * elsewhere. The system's installer makes the same checks: this says so before the listener is asked anything,
     * and in the log. Where the phone does not let an APK's signers be read, the installer is left to decide.
     */
    @JvmStatic
    @Throws(IOException::class)
    @Suppress("DEPRECATION")
    fun signed(context: Context, apk: File) {
        val packages = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val theirs: PackageInfo?
        val ours: PackageInfo
        try {
            theirs = packages.getPackageArchiveInfo(apk.path, flags)
            ours = packages.getPackageInfo(context.packageName, flags)
        } catch (e: Exception) {
            Log.w("Sonora", "update: the APK could not be read here, the installer decides: $e")
            return
        }
        if (theirs == null) throw IOException("not_an_apk")
        if (context.packageName != theirs.packageName) throw IOException("another_app")
        if (build(theirs) < build(ours)) throw IOException("older_build")
        val mine = signers(ours)
        val its = signers(theirs)
        if (mine.isEmpty() || its.isEmpty()) {
            Log.w("Sonora", "update: the signers could not be read here, the installer decides")
            return
        }
        if (mine != its) {
            Log.w("Sonora", "update refused: signed by $its, this app by $mine")
            throw IOException("another_key")
        }
        Log.i("Sonora", "update is signed with this app's key $mine")
    }

    @Suppress("DEPRECATION")
    private fun build(info: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    /** The SHA-256 of each certificate an app or an APK is signed with. */
    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val found = TreeSet<String>()
        var all: Array<Signature>? = null
        // Whether `all` is the history of one rotated key rather than the several keys of one APK.
        var history = false
        // Only asked of a phone that has it: the field is not there before Android 9.
        if (Build.VERSION.SDK_INT >= 28) {
            val signing = info.signingInfo
            if (signing != null) {
                history = !signing.hasMultipleSigners()
                all = if (history) signing.signingCertificateHistory else signing.apkContentsSigners
            }
        }
        if (all == null) all = info.signatures
        if (all == null) return found
        // A key that was rotated lists the earlier ones too: the newest is the one an update has to carry.
        if (history && all.size > 1) all = arrayOf(all[all.size - 1])
        try {
            for (one in all) found.add(hex(MessageDigest.getInstance("SHA-256").digest(one.toByteArray())))
        } catch (e: Exception) {
            found.clear()
        }
        return found
    }

    /** Hands an APK to the system's installer; what comes of it reaches [UpdateReceiver]. Not for the main thread. */
    @JvmStatic
    @Throws(Exception::class)
    fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(apk.length())
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("sonora.apk", 0, apk.length()).use { out ->
                    FileInputStream(apk).use { input ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            val n = input.read(buffer)
                            if (n == -1) break
                            out.write(buffer, 0, n)
                        }
                        session.fsync(out)
                    }
                }
                // The system fills in what came of it, so the intent it sends back has to be one it may change.
                val back = PendingIntent.getBroadcast(
                    context, id, Intent(context, UpdateReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(back.intentSender)
            }
        } catch (e: Exception) {
            try {
                installer.abandonSession(id)
            } catch (ignored: Exception) {
            }
            throw e
        }
    }

    @Throws(IOException::class)
    private fun fetch(url: String, largest: Int): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        connection.useCaches = false
        try {
            val code = connection.responseCode
            if (code != 200) throw IOException("HTTP $code")
            connection.inputStream.use { input ->
                ByteArrayOutputStream().use { bytes ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val n = input.read(buffer)
                        if (n == -1) break
                        if (bytes.size() + n > largest) throw IOException("too_large")
                        bytes.write(buffer, 0, n)
                    }
                    return bytes.toByteArray()
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun hex(bytes: ByteArray): String {
        val out = StringBuilder()
        for (b in bytes) out.append(String.format(Locale.ROOT, "%02x", b))
        return out.toString()
    }
}
