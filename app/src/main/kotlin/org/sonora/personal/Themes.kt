package org.sonora.personal

import android.content.Context
import android.content.res.Configuration
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Locale
import java.util.regex.Pattern
import kotlin.math.max
import kotlin.math.min

/**
 * The desktop's theme files. A theme file names its colours over the dark palette; the app bundles some, and the
 * user adds more from sonorahq.org/themes, whose install buttons are `sonora://theme/` links carrying the whole
 * file. A folder is a family and each file in it a variant, while a loose file is a family of one. Every file is
 * checked as strictly as the desktop checks it, and an install writes a clean copy rebuilt from what was read.
 */
object Themes {
    const val SYSTEM = "system"
    const val DARK = "dark"
    const val LIGHT = "light"

    @JvmField
    val KEYS = arrayOf(
        "background", "foreground", "border", "muted", "overlay", "overlay_foreground", "muted_foreground", "secondary", "secondary_hover",
        "secondary_active", "primary", "primary_foreground", "primary_hover", "danger", "danger_foreground", "danger_hover", "popover", "popover_foreground", "progress_bar",
        "selection", "sidebar", "sidebar_accent", "sidebar_border", "title_bar_border", "table_head", "table_head_foreground", "table_row_border", "table_hover", "table_active", "table_active_border",
    )
    private val COLORS: Set<String> = HashSet(KEYS.asList())
    private const val LINK = "sonora://theme/"
    private const val LINK_LIMIT = 16 * 1024
    private const val VARIANT_LIMIT = 8
    private const val LABEL_LIMIT = 64
    private const val SLUG_LIMIT = 40

    /** The bundled themes in the order the Appearance page lists them, as on the desktop. */
    private val ORDER = listOf(
        "catppuccin/latte", "catppuccin/frappe", "catppuccin/macchiato", "catppuccin/mocha", "rose-pine/main", "rose-pine/moon",
        "rose-pine/dawn", "gruvbox/dark", "gruvbox/dark-hard", "gruvbox/light", "gruvbox/light-hard", "solarized/dark", "solarized/light", "nord", "dracula",
    )

    /** The words of a title, cut as Java's `String.split` cuts them: no empty words at the end. */
    private val WORDS = Pattern.compile("\\s+")

    /** One theme file; its id is its path under the themes folder without the extension, such as `catppuccin/mocha`. */
    class Variant {
        lateinit var id: String
        lateinit var family: String
        lateinit var name: String
        lateinit var title: String
        lateinit var author: String
        @JvmField var bundled = false
        @JvmField val colors: MutableMap<String, Int> = HashMap()
        lateinit var file: JSONObject

        /** Whether its background is light, which is how a family picks the variant that matches the system. */
        fun light(context: Context): Boolean = Themes.light(Themes.palette(context, this)["background"])
    }

    /** A theme as the Appearance page offers it: a name over one or more variants. */
    class Family {
        lateinit var id: String
        lateinit var name: String
        @JvmField var bundled = false
        @JvmField val variants: MutableList<Variant> = ArrayList()

        fun variant(id: String?): Variant? = variants.firstOrNull { it.id == id }
    }

    /** A theme a link offered, checked and waiting for the user to install it or turn it down. */
    class Offer(@JvmField val family: Family, @JvmField val names: List<String>)

    // ---- Palettes ----------------------------------------------------------------------------------

    /** The colours of the built-in dark or light theme, as the app's own resources hold them. */
    @JvmStatic
    fun base(context: Context, dark: Boolean): MutableMap<String, Int> {
        val config = Configuration(context.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            (if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        val themed = context.createConfigurationContext(config)
        val out = HashMap<String, Int>()
        for (key in KEYS) {
            val id = context.resources.getIdentifier("up_$key", "color", context.packageName)
            if (id != 0) out[key] = themed.getColor(id)
        }
        return out
    }

    @JvmStatic
    fun systemDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** A theme file's colours laid over the dark palette, as the desktop lays them. */
    @JvmStatic
    fun palette(context: Context, variant: Variant): MutableMap<String, Int> {
        val out = base(context, true)
        out.putAll(variant.colors)
        return out
    }

    /** The palette for the theme the settings name: system, dark, light or a theme file's id. */
    @JvmStatic
    fun palette(context: Context, id: String?): MutableMap<String, Int> {
        if (DARK == id) return base(context, true)
        if (LIGHT == id) return base(context, false)
        if (SYSTEM != id) {
            for (v in all(context)) {
                if (v.id == id) return palette(context, v)
            }
        }
        return base(context, systemDark(context))
    }

    /** Whether a colour reads as light: its lightness, as the desktop measures it, at least one half. */
    @JvmStatic
    fun light(color: Int?): Boolean {
        if (color == null) return false
        val r = (color shr 16) and 255
        val g = (color shr 8) and 255
        val b = color and 255
        return (max(r, max(g, b)) + min(r, min(g, b))) / 510f >= 0.5f
    }

    // ---- Reading -------------------------------------------------------------------------------------

    /** Six or eight hex digits, the eight with alpha last as on the desktop; Android keeps alpha first. */
    @JvmStatic
    fun color(value: String): Int? {
        var v = value.trim { it <= ' ' }
        if (v.startsWith("#")) v = v.substring(1)
        if ((v.length != 6 && v.length != 8) || !v.matches(Regex("[0-9A-Fa-f]+"))) return null
        val parsed = v.toLong(16)
        return if (v.length == 6) (0xFF000000L or parsed).toInt() else (((parsed and 0xFF) shl 24) or (parsed ushr 8)).toInt()
    }

    /** Checks a theme file as strictly as the desktop: known fields, version 1, a name and author, and only colours. */
    @JvmStatic
    @Throws(Exception::class)
    fun parse(file: JSONObject, id: String, family: String): Variant {
        for (field in file.keys()) {
            if (field !in listOf("name", "author", "version", "theme")) throw Exception("unknown theme file field $field")
        }
        if (file.optInt("version", -1) != 1) throw Exception("unsupported theme format version")
        val title = file.optString("name", "").trim { it <= ' ' }
        val author = file.optString("author", "").trim { it <= ' ' }
        if (title.isEmpty()) throw Exception("theme name is empty")
        if (author.isEmpty()) throw Exception("theme author is empty")
        for (label in arrayOf(title, author)) {
            if (label.codePointCount(0, label.length) > LABEL_LIMIT) throw Exception("theme label is too long")
            for (c in label) {
                if (Character.isISOControl(c) || Character.getType(c) == Character.FORMAT.toInt()) {
                    throw Exception("theme label has control characters")
                }
            }
        }
        val theme = file.optJSONObject("theme") ?: throw Exception("theme must contain an object")
        val variant = Variant()
        variant.id = id
        variant.family = family
        variant.title = title
        variant.name = title
        variant.author = author
        val clean = JSONObject()
        for (field in theme.keys()) {
            if (field !in COLORS) throw Exception("$field is not a theme color")
            val value = theme.get(field)
            if (value !is String) throw Exception("$field is not a valid color")
            val parsed = color(value) ?: throw Exception("$field is not a valid color")
            variant.colors[field] = parsed
            clean.put(field, value)
        }
        variant.file = JSONObject().put("name", title).put("author", author).put("version", 1).put("theme", clean)
        return variant
    }

    /** Every theme: the bundled ones in the desktop's order, then the user's own; a user file with a bundled id replaces it. */
    @JvmStatic
    fun all(context: Context): MutableList<Variant> {
        val found = LinkedHashMap<String, Variant>()
        try {
            for (entry in context.assets.list("themes").orEmpty()) readAsset(context, "themes/$entry", entry, found)
        } catch (ignored: Exception) {
        }
        val bundled = ArrayList(found.values)
        bundled.sortWith(compareBy<Variant> { if (it.id in ORDER) ORDER.indexOf(it.id) else ORDER.size }.thenBy { it.id })
        val out = LinkedHashMap<String, Variant>()
        for (v in bundled) out[v.id] = v
        val entries = folder(context).listFiles()
        if (entries != null) {
            entries.sort()
            for (entry in entries) readFile(entry, entry.name, out)
        }
        return ArrayList(out.values)
    }

    private fun readAsset(context: Context, path: String, name: String, out: MutableMap<String, Variant>) {
        val inside = context.assets.list(path)
        if (inside != null && inside.isNotEmpty()) {
            for (file in inside) {
                if (file.endsWith(".json")) {
                    val id = name + "/" + file.substring(0, file.length - 5)
                    addAsset(context, "$path/$file", id, name, out)
                }
            }
            return
        }
        if (name.endsWith(".json")) {
            val id = name.substring(0, name.length - 5)
            addAsset(context, path, id, id, out)
        }
    }

    private fun addAsset(context: Context, path: String, id: String, family: String, out: MutableMap<String, Variant>) {
        try {
            context.assets.open(path).use { input ->
                val v = parse(JSONObject(read(input)), id, family)
                v.bundled = true
                out[id] = v
            }
        } catch (e: Exception) {
            Log.w("Sonora", "cannot load bundled theme $id: ${e.message}")
        }
    }

    private fun readFile(entry: File, name: String, out: MutableMap<String, Variant>) {
        if (entry.isDirectory) {
            val files = entry.listFiles() ?: return
            files.sort()
            for (f in files) {
                if (f.isFile && f.name.endsWith(".json")) {
                    addFile(f, name + "/" + f.name.substring(0, f.name.length - 5), name, out)
                }
            }
        } else if (name.endsWith(".json")) {
            val id = name.substring(0, name.length - 5)
            addFile(entry, id, id, out)
        }
    }

    private fun addFile(file: File, id: String, family: String, out: MutableMap<String, Variant>) {
        try {
            out[id] = parse(JSONObject(String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)), id, family)
        } catch (e: Exception) {
            Log.w("Sonora", "cannot load theme $id: ${e.message}")
        }
    }

    private fun read(input: InputStream): String {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n == -1) break
            bytes.write(buffer, 0, n)
        }
        return bytes.toString("UTF-8")
    }

    @JvmStatic
    fun folder(context: Context): File = File(context.filesDir, "themes")

    /** Groups the variants into families, named by the words every variant title starts with, as on the desktop. */
    @JvmStatic
    fun catalog(variants: List<Variant>): MutableList<Family> {
        val families = LinkedHashMap<String, Family>()
        for (v in variants) {
            var f = families[v.family]
            if (f == null) {
                f = Family()
                f.id = v.family
                f.bundled = true
                families[v.family] = f
            }
            f.variants.add(v)
            if (!v.bundled) f.bundled = false
        }
        for (f in families.values) name(f)
        val out = families.values.filterTo(ArrayList()) { it.bundled }
        val own = families.values.filterTo(ArrayList()) { !it.bundled }
        own.sortWith(compareBy { it.name.lowercase(Locale.ROOT) })
        out.addAll(own)
        return out
    }

    private fun name(family: Family) {
        if (family.variants.size == 1) {
            val v = family.variants[0]
            family.name = v.title
            v.name = v.title
            return
        }
        val first = WORDS.split(family.variants[0].title)
        var shared = first.size
        for (v in family.variants) {
            val words = WORDS.split(v.title)
            var k = 0
            while (k < shared && k < words.size && words[k] == first[k]) k++
            shared = k
        }
        var whole = false
        for (v in family.variants) if (WORDS.split(v.title).size <= shared) whole = true
        if (shared == 0 || whole) {
            family.name = family.id
            for (v in family.variants) v.name = v.title
            return
        }
        family.name = first.copyOfRange(0, shared).joinToString(" ")
        for (v in family.variants) {
            val words = WORDS.split(v.title)
            v.name = words.copyOfRange(shared, words.size).joinToString(" ")
        }
    }

    // ---- Links and installing --------------------------------------------------------------------------

    @JvmStatic
    fun isLink(text: String?): Boolean = text != null && text.trim { it <= ' ' }.regionMatches(0, LINK, 0, LINK.length, ignoreCase = true)

    /** Reads what a `sonora://theme/` link carries: one theme file, or a family with its files by name. */
    @JvmStatic
    @Throws(Exception::class)
    fun readLink(text: String): Offer {
        val link = text.trim { it <= ' ' }
        if (link.length > LINK_LIMIT) throw Exception("theme link is too long")
        if (!isLink(link)) throw Exception("not a theme link")
        var payload = link.substring(LINK.length)
        if (payload.endsWith("/")) payload = payload.substring(0, payload.length - 1)
        while (payload.endsWith("=")) payload = payload.substring(0, payload.length - 1)
        if (payload.isEmpty() || !payload.matches(Regex("[A-Za-z0-9_-]+"))) throw Exception("theme link is not base64url")
        var json = String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP), StandardCharsets.UTF_8)
        if (json.isNotEmpty() && json[0] == '\uFEFF') json = json.substring(1)
        val value = JSONObject(json)
        val family = Family()
        val names = ArrayList<String>()
        if (value.has("variants")) {
            for (field in value.keys()) {
                if (field != "family" && field != "variants") throw Exception("unknown theme family field $field")
            }
            val id = value.getString("family")
            if (id != slug(id)) throw Exception("family name is not a slug")
            val variants = value.getJSONObject("variants")
            if (variants.length() == 0 || variants.length() > VARIANT_LIMIT) throw Exception("theme family has too many variants")
            val keys = ArrayList<String>()
            for (key in variants.keys()) keys.add(key)
            keys.sort()
            family.id = id
            for (key in keys) {
                if (key != slug(key)) throw Exception("variant name is not a slug")
                val v = parse(variants.getJSONObject(key), "$id/$key", id)
                family.variants.add(v)
                names.add(key)
            }
        } else {
            val v = parse(value, "", "")
            val id = slug(v.title)
            if (id.isEmpty()) throw Exception("theme name has no letters")
            v.id = id
            v.family = id
            family.id = id
            family.variants.add(v)
            names.add(id)
        }
        name(family)
        return Offer(family, names)
    }

    /** Lowercase letters and digits joined by single hyphens, at most 40 bytes, as the desktop names theme files. */
    @JvmStatic
    fun slug(text: String): String {
        val out = StringBuilder()
        var gap = false
        for (c in text.lowercase(Locale.ROOT)) {
            if (c in 'a'..'z' || c in '0'..'9') {
                if (gap && out.isNotEmpty()) out.append('-')
                out.append(c)
                gap = false
            } else {
                gap = true
            }
            if (out.length >= SLUG_LIMIT) break
        }
        return out.toString()
    }

    /**
     * Writes the offer into the themes folder and returns the id of the variant to select. An installed family with
     * the same id, name and author is replaced; otherwise the first free numbered id is taken.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun install(context: Context, offer: Offer, preferLight: Boolean): String {
        val folder = folder(context)
        if (!folder.isDirectory && !folder.mkdirs()) throw Exception("cannot make the themes folder")
        val taken = hashSetOf(SYSTEM, DARK, LIGHT)
        for (v in all(context)) {
            if (v.bundled) {
                taken.add(v.family)
                taken.add(v.id)
            }
        }
        val folderFamily = offer.family.variants[0].id.contains("/")
        var id = offer.family.id
        val author = offer.family.variants[0].author
        for (n in 1..100) {
            val candidate = if (n == 1) id else "$id-$n"
            if (candidate in taken) continue
            val dir = File(folder, candidate)
            val loose = File(folder, "$candidate.json")
            if (!dir.exists() && !loose.exists()) {
                id = candidate
                break
            }
            var existing: Family? = null
            for (f in catalog(all(context))) if (f.id == candidate && !f.bundled) existing = f
            if (existing != null && existing.name == offer.family.name && existing.variants[0].author == author) {
                delete(dir)
                loose.delete()
                id = candidate
                break
            }
            if (n == 100) throw Exception("no free theme name")
        }
        val written = ArrayList<String>()
        if (folderFamily) {
            val dir = File(folder, id)
            if (!dir.mkdirs()) throw Exception("cannot make the theme folder")
            for (i in offer.family.variants.indices) {
                write(File(dir, offer.names[i] + ".json"), offer.family.variants[i].file)
                written.add(id + "/" + offer.names[i])
            }
        } else {
            write(File(folder, "$id.json"), offer.family.variants[0].file)
            written.add(id)
        }
        // The variant that matches the phone's light or dark look is the one chosen, as choosing a card does.
        for (i in offer.family.variants.indices) {
            if (offer.family.variants[i].light(context) == preferLight) return written[i]
        }
        return written[0]
    }

    /** Deletes one of the user's families from the themes folder. */
    @JvmStatic
    fun remove(context: Context, family: Family) {
        if (family.bundled) return
        val folder = folder(context)
        delete(File(folder, family.id))
        File(folder, family.id + ".json").delete()
    }

    private fun write(file: File, json: JSONObject) {
        Files.write(file.toPath(), json.toString(2).toByteArray(StandardCharsets.UTF_8))
    }

    private fun delete(file: File) {
        file.listFiles()?.forEach { delete(it) }
        file.delete()
    }
}
