package org.sonora.personal

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.LocaleList
import android.util.DisplayMetrics
import android.util.Log
import android.util.SparseArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale

/**
 * The languages Sonora does not carry itself. The app is written in six languages; every other one is a pack,
 * written in the repository's languages/ folder and listed in the index published with them, which a listener
 * downloads from GitHub only when they pick it. A pack is a file of the app's strings by name, so the app stays the
 * size of six languages.
 *
 * An installed pack whose language is the one the app runs in stands in for the English strings: every screen and
 * service hands out [PackResources] in place of its own, and a string the pack leaves out stays English.
 */
object Languages {
    /**
     * Where the packs are published: a repository of their own that anyone can read, as GitHub serves it. The app's
     * repository is private, and GitHub hands a private repository's files to nobody who is not signed in to it, so
     * the packs in languages/ are copied there with `scripts/language-packs.py publish`, which writes their index too.
     */
    const val SOURCE = "https://raw.githubusercontent.com/77KiD/sonora-android-languages/main/"

    /** The languages the app carries itself, which no pack replaces. */
    private val BUILT_IN = arrayOf("en", "zh", "ja", "ko", "es")

    /** A pack bigger than this is refused. */
    private const val LARGEST = 2 * 1024 * 1024

    /** One pack as the index lists it. */
    class Pack(
        @JvmField val tag: String,
        @JvmField val name: String,
        @JvmField val file: String,
        @JvmField val sha256: String,
        @JvmField val size: Int,
    )

    /** Bumped whenever a pack is installed or removed, so every screen picks the change up. */
    @Volatile
    private var generation = 0
    private val loaded = HashMap<String, MutableMap<String, String>>()

    private fun dir(context: Context): File {
        val dir = File(context.filesDir, "languages")
        dir.mkdirs()
        return dir
    }

    private fun file(context: Context, tag: String): File = File(dir(context), tag.replace(Regex("[^A-Za-z0-9-]"), "") + ".json")

    // ---- What is installed -------------------------------------------------------------------------

    /** The installed packs as tag and name, in the order of their names. */
    @JvmStatic
    fun installed(context: Context): MutableList<Array<String>> {
        val found = ArrayList<Array<String>>()
        val files = dir(context).listFiles { _, name -> name.endsWith(".json") }
        if (files != null) {
            for (f in files) {
                val tag = f.name.substring(0, f.name.length - 5)
                val name = context.getSharedPreferences("languages", 0).getString("name_$tag", tag) ?: tag
                found.add(arrayOf(tag, name))
            }
        }
        found.sortWith { a, b -> a[1].compareTo(b[1], ignoreCase = true) }
        return found
    }

    @JvmStatic
    fun isInstalled(context: Context, tag: String): Boolean = file(context, tag).isFile

    /** The checksum of the installed copy of a pack, to tell an update from it. */
    @JvmStatic
    fun installedSha(context: Context, tag: String): String =
        context.getSharedPreferences("languages", 0).getString("sha_$tag", "").orEmpty()

    /** The name of an installed pack, or null. */
    @JvmStatic
    fun name(context: Context, tag: String?): String? {
        for (pack in installed(context)) {
            if (pack[0].equals(tag, ignoreCase = true)) return pack[1]
        }
        return null
    }

    // ---- GitHub ------------------------------------------------------------------------------------

    /** The packs published on GitHub. Not for the main thread. */
    @JvmStatic
    @Throws(Exception::class)
    fun available(): MutableList<Pack> {
        val index = JSONObject(String(fetch(SOURCE + "index.json"), StandardCharsets.UTF_8))
        val packs = index.getJSONArray("packs")
        val found = ArrayList<Pack>()
        for (i in 0 until packs.length()) {
            val p = packs.getJSONObject(i)
            val file = p.getString("file")
            if (!file.matches(Regex("[A-Za-z0-9-]+\\.json"))) continue
            found.add(Pack(p.getString("tag"), p.getString("name"), file, p.getString("sha256"), p.optInt("size")))
        }
        found.sortWith { a, b -> a.name.compareTo(b.name, ignoreCase = true) }
        return found
    }

    /** Downloads a pack, checks it is the file the index names, and puts it in place. Not for the main thread. */
    @JvmStatic
    @Throws(Exception::class)
    fun install(context: Context, pack: Pack) {
        val data = fetch(SOURCE + pack.file)
        if (!hex(MessageDigest.getInstance("SHA-256").digest(data)).equals(pack.sha256, ignoreCase = true)) throw IOException("checksum")
        val parsed = JSONObject(String(data, StandardCharsets.UTF_8))
        if (pack.tag != parsed.optString("tag") || parsed.optJSONObject("strings") == null) throw IOException("not_a_pack")
        val target = file(context, pack.tag)
        val part = File(target.path + ".part")
        FileOutputStream(part).use { out -> out.write(data) }
        if (!part.renameTo(target)) {
            part.delete()
            throw IOException("rename")
        }
        context.getSharedPreferences("languages", 0).edit()
            .putString("name_" + pack.tag, pack.name)
            .putString("sha_" + pack.tag, pack.sha256)
            .apply()
        synchronized(loaded) { loaded.remove(pack.tag) }
        generation++
        Log.i("Sonora", "language pack ${pack.tag} installed, ${data.size} bytes")
    }

    @JvmStatic
    fun remove(context: Context, tag: String) {
        file(context, tag).delete()
        context.getSharedPreferences("languages", 0).edit().remove("name_$tag").remove("sha_$tag").apply()
        synchronized(loaded) { loaded.remove(tag) }
        generation++
    }

    private fun fetch(url: String): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        try {
            val code = connection.responseCode
            if (code != 200) throw IOException("HTTP $code")
            return connection.inputStream.use { input ->
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n == -1) break
                    if (bytes.size() + n > LARGEST) throw IOException("too_large")
                    bytes.write(buffer, 0, n)
                }
                bytes.toByteArray()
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

    // ---- Using a pack ------------------------------------------------------------------------------

    /**
     * The languages the listener asked for, in their order. A screen's own configuration cannot say: where it lists
     * more than one, Android moves the first one the app carries resources for to the front, so a pack's language,
     * which the app carries nothing for, falls behind the phone's next language and its pack would never be used.
     */
    @JvmStatic
    fun wanted(context: Context, now: Configuration): LocaleList {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                val manager = context.getSystemService(LocaleManager::class.java)
                if (manager != null) {
                    val chosen = manager.applicationLocales
                    return if (chosen.isEmpty) manager.systemLocales else chosen
                }
            } else {
                val tag = context.getSharedPreferences("view", 0).getString("language", "")
                if (!tag.isNullOrEmpty()) return LocaleList.forLanguageTags(tag)
            }
        } catch (e: Exception) {
            Log.w("Sonora", "languages asked for unknown: $e")
        }
        return now.locales
    }

    /** The installed pack for the first of `locales` Sonora can show, or null when that is one of its own languages. */
    @JvmStatic
    fun tagFor(context: Context, locales: LocaleList): String? {
        val installed = installed(context)
        for (i in 0 until locales.size()) {
            val locale = locales[i]
            val language = language(locale)
            if (language in BUILT_IN) return null
            var match: String? = null
            for (pack in installed) {
                val packed = Locale.forLanguageTag(pack[0])
                if (language(packed) != language) continue
                // Portuguese is Brazil's for Brazil and a phone that names no country, as the phone picks its own words, and Portugal's elsewhere;
                // the other one stands in when only it is installed.
                val brazil = "BR" == locale.country || locale.country.isEmpty()
                if (match == null || (language == "pt" && brazil == (packed.country == "BR"))) match = pack[0]
            }
            if (match != null) return match
        }
        return null
    }

    /** Indonesian, Hebrew and Yiddish are named by their old codes on some phones. */
    private fun language(locale: Locale): String =
        when (val language = locale.language) {
            "in" -> "id"
            "iw" -> "he"
            "ji" -> "yi"
            else -> language
        }

    private fun load(context: Context, tag: String): MutableMap<String, String> {
        synchronized(loaded) {
            var words = loaded[tag]
            if (words != null) return words
            words = HashMap()
            try {
                val strings = JSONObject(String(Files.readAllBytes(file(context, tag).toPath()), StandardCharsets.UTF_8)).getJSONObject("strings")
                for (key in strings.keys()) words[key] = strings.getString(key)
            } catch (e: Exception) {
                Log.w("Sonora", "language pack $tag unreadable: $e")
            }
            loaded[tag] = words
            return words
        }
    }

    /** A screen's or service's resources with the pack of its language over them, kept until the language, the configuration or the packs change. */
    class Holder {
        private var source: Resources? = null
        private var made: Resources? = null
        private var seen: Configuration? = null
        private var madeAt = -1

        @Synchronized
        fun get(context: Context, base: Resources): Resources {
            val now = base.configuration
            val kept = made
            if (kept != null && source === base && madeAt == generation && now == seen) return kept
            source = base
            seen = Configuration(now)
            madeAt = generation
            var result = base
            made = result
            try {
                val tag = tagFor(context, wanted(context, now))
                if (tag != null) {
                    val words = load(context, tag)
                    if (words.isNotEmpty()) {
                        result = PackResources(base, words)
                        made = result
                    }
                }
            } catch (e: Exception) {
                Log.w("Sonora", "language pack not applied: $e")
            }
            return result
        }
    }

    private val APP = Holder()

    /** A string in the language Sonora is shown in, for code that holds a context that is not one of its screens or services. */
    @JvmStatic
    fun string(context: Context, id: Int, vararg args: Any?): String {
        var resources = context.resources
        if (resources !is PackResources) resources = APP.get(context.applicationContext, resources)
        return if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args)
    }

    /**
     * Resources whose strings come from a pack where it has them. Everything else is the screen's own resources, asked directly, so a
     * configuration change it takes in place, as a turn of the phone, holds here too.
     */
    @Suppress("DEPRECATION")
    class PackResources(private val base: Resources, private val words: Map<String, String>) :
        Resources(base.assets, base.displayMetrics, base.configuration) {
        private val found = SparseArray<String>()
        private val absent = SparseArray<Boolean>()

        private fun word(id: Int): String? {
            synchronized(found) {
                val known = found.get(id)
                if (known != null) return known
                if (absent.get(id) != null) return null
            }
            var word: String? = null
            try {
                if ("string" == base.getResourceTypeName(id)) word = words[base.getResourceEntryName(id)]
            } catch (ignored: Resources.NotFoundException) {
            }
            synchronized(found) {
                if (word != null) found.put(id, word) else absent.put(id, true)
            }
            return word
        }

        override fun getText(id: Int): CharSequence = word(id) ?: base.getText(id)

        override fun getText(id: Int, def: CharSequence?): CharSequence? = word(id) ?: base.getText(id, def)

        override fun getString(id: Int): String = word(id) ?: base.getString(id)

        override fun getString(id: Int, vararg args: Any?): String {
            val w = word(id)
            return if (w != null) String.format(base.configuration.locales[0], w, *args) else base.getString(id, *args)
        }

        override fun getConfiguration(): Configuration = base.configuration

        override fun getDisplayMetrics(): DisplayMetrics = base.displayMetrics

        override fun getColor(id: Int, theme: Resources.Theme?): Int = base.getColor(id, theme)

        override fun getDrawable(id: Int, theme: Resources.Theme?): Drawable? = base.getDrawable(id, theme)

        override fun getFont(id: Int): Typeface = base.getFont(id)

        override fun getDimension(id: Int): Float = base.getDimension(id)

        override fun getDimensionPixelSize(id: Int): Int = base.getDimensionPixelSize(id)

        override fun getDimensionPixelOffset(id: Int): Int = base.getDimensionPixelOffset(id)

        override fun getInteger(id: Int): Int = base.getInteger(id)

        override fun getBoolean(id: Int): Boolean = base.getBoolean(id)

        override fun getIdentifier(name: String?, type: String?, pkg: String?): Int = base.getIdentifier(name, type, pkg)
    }
}
