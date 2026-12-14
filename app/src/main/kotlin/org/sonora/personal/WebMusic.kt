// Track and Catalog are still Java classes seen only inside the package, which a public Kotlin function may not
// name. They become public with their own move to Kotlin, and this line goes then.
@file:Suppress("EXPOSED_PARAMETER_TYPE", "EXPOSED_FUNCTION_RETURN_TYPE")

package org.sonora.personal

import android.content.Context
import android.os.SystemClock
import android.text.Html
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

/**
 * Deezer and Apple Music as the desktop reads them: the account's songs and playlists, the catalog search, the
 * covers. Deezer plays whole as it does on the desktop: this class finds where the song is and its key, and
 * [DeezerAudio] reads it; the 30-second preview Deezer publishes plays when that cannot be had. Apple Music plays whole through the
 * phone's own Widevine, which [StreamPlayer] drives; what is here is where the song is and the license
 * exchange. Tokens and answers are never logged.
 */
object WebMusic {
    private const val MOST = 30000
    const val FIREFOX = "Mozilla/5.0 (X11; Linux x86_64; rv:142.0) Gecko/20100101 Firefox/142.0"
    const val SAFARI = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15"

    /** Ids and picture kinds are checked against these before they go into an address. */
    private val DIGITS = Regex("\\d+")
    private val POSITIVE = Regex("[1-9][0-9]*")
    private val LOWER_CASE = Regex("[a-z]+")

    private class Answer(val code: Int, val text: String, val headers: Map<String?, List<String>?>?)

    private fun enc(text: String): String = URLEncoder.encode(text, "UTF-8")

    /** Trims as Java's `String.trim` does, which is what every answer here was written against: anything up to a space, and nothing else. */
    private fun String.trimmed(): String = trim { it <= ' ' }

    /** Splits as Java's `String.split` does: on a regular expression, the empty pieces at the end left out. */
    private fun String.pieces(separator: String): Array<String> = Pattern.compile(separator).split(this)

    /** One https call that answers with its status, body and headers whatever the status is. */
    private fun call(url: String, body: String?, headers: Map<String, String>): Answer =
        call(if (body == null) "GET" else "POST", url, body, headers)

    /** One request by the method named. A POST that says nothing still sends a body, an empty one. */
    private fun call(method: String, url: String, body: String?, headers: Map<String, String>): Answer {
        val uri = URI.create(url)
        if ("https" != uri.scheme) throw IllegalArgumentException("address")
        val connection = uri.toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 12000
        connection.readTimeout = 30000
        for ((name, value) in headers) connection.setRequestProperty(name, value)
        try {
            connection.requestMethod = method
            if (body != null || method == "POST") {
                connection.doOutput = true
                val bytes = (body ?: "").toByteArray(StandardCharsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { out -> out.write(bytes) }
            }
            val code = connection.responseCode
            val answered: Map<String?, List<String>?>? = connection.headerFields
            val stream: InputStream? = if (code >= 400) connection.errorStream else connection.inputStream
            val text = stream.use {
                ByteArrayOutputStream().use { bytes ->
                    val buffer = ByteArray(16384)
                    if (stream != null) {
                        while (true) {
                            val n = stream.read(buffer)
                            if (n == -1) break
                            if (bytes.size() + n > 48 * 1024 * 1024) throw IOException("response too large")
                            bytes.write(buffer, 0, n)
                        }
                    }
                    bytes.toString("UTF-8")
                }
            }
            return Answer(code, text, answered)
        } finally {
            connection.disconnect()
        }
    }

    private fun first(o: JSONObject, vararg keys: String): String {
        for (key in keys) {
            val value = o.opt(key)
            if (value is String || value is Number) return value.toString()
        }
        return ""
    }

    /** Text to show: some catalog entries are stored with HTML references such as `J&#039;ai`. */
    private fun plain(text: String): String =
        if (text.indexOf('&') < 0) text else Html.fromHtml(text, Html.FROM_HTML_MODE_LEGACY).toString()

    private fun on(host: String?, base: String): Boolean = host != null && (host == base || host.endsWith(".$base"))

    private fun from(url: String?, vararg bases: String): Boolean {
        try {
            val uri = URI.create(url)
            if ("https" != uri.scheme) return false
            for (base in bases) if (on(uri.host, base)) return true
        } catch (ignored: Exception) {
        }
        return false
    }

    /** Forgets what is held in memory for an account that was let go. */
    @JvmStatic
    fun reset(kind: String) {
        if (kind == "deezer") {
            synchronized(DEEZER) {
                arl = null
                sid = ""
                form = ""
                user = ""
                loved = ""
                userName = ""
                family = false
                JAR.clear()
            }
        } else {
            synchronized(APPLE) {
                member = null
                storefront = null
            }
        }
    }

    // ---- Shared entry points -----------------------------------------------------------------------
    @JvmStatic
    @Throws(Exception::class)
    fun songs(context: Context, kind: String): MutableList<Track> =
        if (kind == "deezer") deezerSongs(context) else appleSongs(context)

    @JvmStatic
    @Throws(Exception::class)
    fun playlists(context: Context, kind: String): JSONArray =
        if (kind == "deezer") deezerPlaylists(context) else applePlaylists(context)

    @JvmStatic
    @Throws(Exception::class)
    fun playlist(context: Context, kind: String, id: String): MutableList<Track> =
        if (kind == "deezer") deezerList(context, id) else appleList(context, id)

    @JvmStatic
    @Throws(Exception::class)
    fun search(context: Context, kind: String, query: String): MutableList<Track> {
        val found = ArrayList<Track>()
        if (kind == "deezer") {
            // The public api answers nothing where Deezer is not sold, so the account's own gateway is asked then.
            try {
                deezerGather(deezerPublic("/search?q=" + enc(query) + "&limit=50").optJSONArray("data"), found)
            } catch (unavailable: IOException) {
            }
            if (found.isEmpty()) {
                deezerGather(
                    gateway(
                        context, "search.music",
                        JSONObject().put("query", query).put("filter", "ALL").put("output", "TRACK").put("start", 0).put("nb", 50)
                    ).optJSONArray("data"),
                    found
                )
            }
            return found
        }
        val results = apple(context, "/catalog/" + storefront(context) + "/search?term=" + enc(query) + "&types=songs&limit=25")
            .optJSONObject("results")
        val songs = results?.optJSONObject("songs")
        appleGather(songs?.optJSONArray("data"), found)
        return found
    }

    /** Where a song's preview plays from: the 30 seconds the service gives everyone, unprotected. */
    @JvmStatic
    @Throws(Exception::class)
    fun preview(context: Context, track: Track): String {
        val url = if (track.source == "deezer") deezerPreview(context, track.id) else applePreview(context, track.id)
        if (url == null) throw IOException("no_stream")
        val own = if (track.source == "deezer") from(url, "dzcdn.net") else from(url, "apple.com", "mzstatic.com")
        if (!own) throw IOException("no_stream")
        return url
    }

    /** A cover kept by its address is fetched only from the service's own picture hosts. */
    @JvmStatic
    fun picture(kind: String, kept: String?): String? {
        val own = if (kind == "deezer") from(kept, "dzcdn.net") else from(kept, "mzstatic.com", "apple.com")
        return if (own) kept else null
    }

    // ---- Deezer ------------------------------------------------------------------------------------
    // The web player's own gateway, carrying the sign-in cookie, as the desktop calls it.
    private const val GATEWAY = "https://www.deezer.com/ajax/gw-light.php"
    private const val DEEZER_API = "https://api.deezer.com"
    private val DEEZER = Any()
    private val JAR: MutableMap<String, String> = LinkedHashMap()
    private var arl: String? = null
    private var sid = ""
    private var form = ""
    private var user = ""
    private var loved = ""
    private var userName = ""
    private var license = ""
    private var family = false

    /** One gateway round trip. The gateway answers 200 to almost everything, so its `error` field decides. */
    private fun gatewayOnce(context: Context, method: String, token: String, body: JSONObject?): JSONObject {
        val results = gatewayRaw(context, method, token, body)
        return if (results is JSONObject) results else JSONObject()
    }

    /** The same round trip, for a call whose results may be a list. */
    private fun gatewayRaw(context: Context, method: String, token: String, body: JSONObject?): Any? {
        val cookie = StringBuilder("arl=").append(arl)
        if (sid.isNotEmpty()) cookie.append("; sid=").append(sid)
        for ((name, value) in JAR) cookie.append("; ").append(name).append('=').append(value)
        val headers = HashMap<String, String>()
        headers["Cookie"] = cookie.toString()
        headers["User-Agent"] = FIREFOX
        if (body != null) headers["Content-Type"] = "text/plain;charset=UTF-8"
        val got = call(
            GATEWAY + "?method=" + enc(method) + "&input=3&api_version=1.0&api_token=" + enc(token) +
                (if (body == null) "" else "&cid=" + Math.floorMod(System.nanoTime(), 1000000000L)),
            body?.toString(),
            headers
        )
        adopt(context, got.headers)
        val answer = JSONObject(got.text)
        val error = answer.opt("error")
        if (error is JSONObject && error.length() > 0 || error is JSONArray && error.length() > 0) throw IOException("refused")
        return answer.opt("results")
    }

    /** Takes the cookies an answer sets, as a browser would. A renewed arl replaces the one kept. */
    private fun adopt(context: Context, headers: Map<String?, List<String>?>?) {
        if (headers == null) return
        for ((key, cookies) in headers) {
            if (key == null || !key.equals("Set-Cookie", ignoreCase = true) || cookies == null) continue
            for (cookie in cookies) {
                val parts = cookie.pieces(";")
                val sign = parts[0].indexOf('=')
                if (sign <= 0) continue
                val name = parts[0].substring(0, sign).trimmed()
                val value = parts[0].substring(sign + 1).trimmed()
                var expired = value.isEmpty() || value == "deleted"
                for (i in 1 until parts.size) {
                    val attribute = parts[i].trimmed().lowercase(Locale.ROOT)
                    if (attribute.startsWith("max-age=")) {
                        val age = attribute.substring(8).trimmed()
                        if (age.startsWith("0") || age.startsWith("-")) expired = true
                    }
                }
                if (name == "arl") {
                    val fresh = WebAccount.token("deezer", "arl=$value")
                    if (fresh.isNotEmpty() && fresh != arl) {
                        arl = fresh
                        try {
                            WebAccount.keep(context, "deezer", fresh)
                        } catch (ignored: Exception) {
                        }
                    }
                } else if (name == "sid") {
                    if (!expired) sid = value
                } else if (expired) {
                    JAR.remove(name)
                } else if (JAR.size < 32 || JAR.containsKey(name)) {
                    JAR[name] = value
                }
            }
        }
    }

    /** A fresh form token, and who is signed in. A refused or expired arl answers user 0. */
    private fun refresh(context: Context) {
        val results = gatewayOnce(context, "deezer.getUserData", "", JSONObject())
        val who = results.optJSONObject("USER")
        val id = if (who == null) "" else first(who, "USER_ID")
        if (who == null || id.isEmpty() || id == "0") throw IOException("rejected")
        val list = first(who, "LOVEDTRACKS_ID")
        user = id
        form = results.optString("checkForm")
        loved = if (list == "0") "" else list
        // A family plan has other profiles the session can go on as.
        val multi = who.optJSONObject("MULTI_ACCOUNT")
        family = multi != null && truthy(multi.opt("ENABLED"))
        userName = plain(first(who, "BLOG_NAME"))
        // The same answer carries the account's stream license, which Deezer asks for with every song's address.
        val options = who.optJSONObject("OPTIONS")
        license = if (options == null) "" else options.optString("license_token")
    }

    /** Opens the session: the ping answers the session id the form token is bound to. */
    private fun open(context: Context) {
        if (arl == null) {
            arl = WebAccount.kept(context, "deezer")
            sid = ""
            form = ""
            JAR.clear()
            if (arl == null) throw IOException("signed_out")
        }
        // The family profile picked earlier: the gateway reads this cookie when it logs the session in from the
        // arl, which would otherwise answer as the account's owner.
        val profile = context.getSharedPreferences("deezer", 0).getString("profile", "")!!
        if (profile.isNotEmpty()) JAR[FAMILY_COOKIE] = profile
        if (sid.isEmpty()) sid = gatewayOnce(context, "deezer.ping", "", null).optString("SESSION")
        refresh(context)
        if (profile.isNotEmpty() && profile != user) {
            try {
                switchTo(context, profile)
            } catch (e: Exception) {
                // A profile that can no longer be switched to is let go, and the account goes on as itself.
                Log.w("Sonora", "deezer profile " + e.message)
                context.getSharedPreferences("deezer", 0).edit().remove("profile").apply()
                JAR.remove(FAMILY_COOKIE)
                refresh(context)
            }
        }
    }

    private const val FAMILY_COOKIE = "familyUserId"

    private fun truthy(value: Any?): Boolean = when (value) {
        is Boolean -> value
        is Number -> value.toDouble() != 0.0
        is String -> value == "1" || value == "true"
        else -> false
    }

    /** Moves the session to a family profile the way the web player does, then reads who is signed in again. */
    private fun switchTo(context: Context, id: String) {
        if (user == id) {
            JAR[FAMILY_COOKIE] = id
            return
        }
        val account: Any = if (id.matches(Regex("\\d{1,18}"))) id.toLong() else id
        val asked = JSONObject().put("account_id", account)
        try {
            gatewayOnce(context, "user.loginMulti", form, asked)
        } catch (refused: IOException) {
            if ("refused" != refused.message) throw refused
            refresh(context)
            gatewayOnce(context, "user.loginMulti", form, asked)
        }
        JAR[FAMILY_COOKIE] = id
        try {
            gatewayOnce(context, "deezer.userAutolog", form, JSONObject())
        } catch (e: Exception) {
            Log.d("Sonora", "deezer autolog " + e.message)
        }
        refresh(context)
        if (user != id) throw IOException("profile")
    }

    /**
     * The family profiles this session can go on as, the one it is on among them, as {id, name, detail, current}.
     * Empty for an account with no family plan.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun deezerProfiles(context: Context): JSONArray {
        synchronized(DEEZER) {
            if (form.isEmpty()) open(context)
            val out = JSONArray()
            if (!family) return out
            val results = try {
                gatewayRaw(context, "deezer.getChildAccounts", form, JSONObject())
            } catch (refused: IOException) {
                if ("refused" != refused.message) throw refused
                refresh(context)
                gatewayRaw(context, "deezer.getChildAccounts", form, JSONObject())
            }
            val members = when (results) {
                is JSONArray -> results
                is JSONObject -> results.optJSONArray("data")
                else -> null
            }
            var listed = false
            if (members != null) {
                for (i in 0 until members.length()) {
                    val member = members.optJSONObject(i)
                    val extra = member?.optJSONObject("EXTRA_FAMILY")
                    if (member == null || extra == null || !truthy(extra.opt("IS_LOGGABLE_AS"))) continue
                    val id = first(member, "USER_ID")
                    if (id.isEmpty() || id == "0") continue
                    val name = plain(first(member, "BLOG_NAME"))
                    if (id == user) listed = true
                    out.put(
                        JSONObject().put("id", id).put("name", if (name.isEmpty()) "Deezer" else name)
                            .put("detail", plain(first(extra, "CAPTION")).trimmed()).put("current", id == user)
                    )
                }
            }
            if (listed) return out
            val with = JSONArray().put(
                JSONObject().put("id", user).put("name", if (userName.isEmpty()) "Deezer" else userName).put("detail", "").put("current", true)
            )
            for (i in 0 until out.length()) with.put(out.get(i))
            return with
        }
    }

    /** Goes on as another family profile, and keeps the choice for the next time the app opens. */
    @JvmStatic
    @Throws(Exception::class)
    fun deezerSwitch(context: Context, id: String) {
        synchronized(DEEZER) {
            if (form.isEmpty()) open(context)
            switchTo(context, id)
            context.getSharedPreferences("deezer", 0).edit().putString("profile", id).apply()
        }
    }

    /** A gateway call with the form token, asked once more with a new token when the first is refused. */
    private fun gateway(context: Context, method: String, body: JSONObject?): JSONObject {
        synchronized(DEEZER) {
            if (form.isEmpty()) open(context)
            return try {
                gatewayOnce(context, method, form, body)
            } catch (refused: IOException) {
                if ("refused" != refused.message) throw refused
                refresh(context)
                gatewayOnce(context, method, form, body)
            }
        }
    }

    /** Who is signed in and the id of the loved tracks list, in that order. */
    private fun deezerWho(context: Context): Pair<String, String> {
        synchronized(DEEZER) {
            if (form.isEmpty()) open(context)
            return Pair(user, loved)
        }
    }

    /** The public api, asked again after a wait when its quota is spent. */
    private fun deezerPublic(path: String): JSONObject {
        var attempt = 0
        while (true) {
            val answer = JSONObject(call(DEEZER_API + path, null, mapOf("User-Agent" to FIREFOX, "Accept" to "application/json")).text)
            val error = answer.optJSONObject("error") ?: return answer
            if ((error.optInt("code") != 4 && error.optInt("code") != 700) || attempt >= 3) throw IOException("refused")
            Thread.sleep(1000L shl attempt)
            attempt++
        }
    }

    private fun deezerImage(kind: String, hash: String): String =
        if (hash.matches(Regex("[0-9a-fA-F]+(-[0-9a-fA-F]+)*"))) "https://cdn-images.dzcdn.net/images/$kind/$hash/500x500-000000-80-0-0.jpg" else ""

    private fun deezerCover(o: JSONObject): String {
        val built = deezerImage("cover", first(o, "md5_image", "ALB_PICTURE", "picture").trimmed())
        if (built.isNotEmpty()) return built
        val link = first(o, "cover_big", "picture_big")
        return if (from(link, "dzcdn.net")) link else ""
    }

    private fun names(list: JSONArray?, into: StringBuilder, vararg keys: String) {
        if (list == null) return
        for (i in 0 until list.length()) {
            val name = when (val one = list.opt(i)) {
                is JSONObject -> plain(first(one, *keys))
                is String -> plain(one)
                else -> ""
            }
            if (name.isEmpty()) continue
            if (into.isNotEmpty()) into.append(", ")
            into.append(name)
        }
    }

    /** Every artist a song credits. The gateway lists them under ARTISTS, the public api under `contributors`. */
    private fun deezerArtists(o: JSONObject): String {
        val out = StringBuilder()
        names(o.optJSONArray("ARTISTS") ?: o.optJSONArray("contributors"), out, "ART_NAME", "name")
        if (out.isNotEmpty()) return out.toString()
        val credits = o.optJSONObject("SNG_CONTRIBUTORS")
        if (credits != null) names(credits.optJSONArray("main_artist") ?: credits.optJSONArray("mainartist"), out)
        if (out.isNotEmpty()) return out.toString()
        val artist = o.optJSONObject("artist")
        val name = if (artist == null) "" else plain(first(artist, "name"))
        return if (name.isEmpty()) plain(first(o, "ART_NAME", "artist_name")) else name
    }

    /** A unix time, or the gateway's `YYYY-MM-DD HH:MM:SS`, in milliseconds; 0 when there is neither. */
    private fun deezerWhen(text: String): Long {
        if (text.isEmpty()) return 0
        try {
            return text.toLong() * 1000
        } catch (ignored: NumberFormatException) {
        }
        return try {
            val at = if (text.length > 10) LocalDateTime.parse(text.replace(' ', 'T')) else LocalDate.parse(text).atStartOfDay()
            at.toEpochSecond(ZoneOffset.UTC) * 1000
        } catch (e: Exception) {
            0
        }
    }

    /** One song from either api: the gateway names its fields in capitals, the public api in lower case. */
    private fun deezerSong(o: JSONObject): Track? {
        val id = first(o, "SNG_ID", "id")
        if (id.isEmpty() || id == "0") return null
        var title = plain(first(o, "SNG_TITLE", "title", "TITLE"))
        val version = plain(first(o, "VERSION", "title_version")).trimmed()
        if (version.isNotEmpty() && !title.contains(version)) title = "$title $version"
        val album = o.optJSONObject("album")
        var name = if (album == null) "" else plain(first(album, "title"))
        if (name.isEmpty()) name = plain(first(o, "ALB_TITLE"))
        var cover = if (album == null) "" else deezerCover(album)
        if (cover.isEmpty()) cover = deezerCover(o)
        val seconds = try {
            first(o, "DURATION", "duration").toLong()
        } catch (ignored: NumberFormatException) {
            0L
        }
        val t = Track(id, title, deezerArtists(o), name, "deezer", seconds * 1000, cover)
        t.added = deezerWhen(first(o, "ADDED_AT", "time_add", "DATE_ADD"))
        return if (title.isEmpty()) null else t
    }

    private fun deezerGather(rows: JSONArray?, into: MutableList<Track>): Int {
        if (rows == null) return 0
        for (i in 0 until rows.length()) {
            val o = rows.optJSONObject(i)
            val t = if (o == null) null else deezerSong(o)
            if (t != null) into.add(t)
        }
        return rows.length()
    }

    /** A playlist's songs, a page at a time; a playlist can run to thousands. */
    private fun deezerList(context: Context, id: String): MutableList<Track> {
        val found = ArrayList<Track>()
        // An album opens the way a playlist does, named with `album:` before its id. Its songs come without
        // the album they are on, which is put back here.
        if (id.startsWith("album:")) {
            if (!id.substring(6).matches(DIGITS)) throw IOException("album_id")
            val album = deezerPublic("/album/" + id.substring(6))
            val tracks = album.optJSONObject("tracks")
            val rows = tracks?.optJSONArray("data")
            val about = JSONObject().put("title", album.optString("title")).put("md5_image", album.optString("md5_image"))
                .put("cover_big", album.optString("cover_big"))
            if (rows != null) {
                for (i in 0 until rows.length()) {
                    val o = rows.optJSONObject(i) ?: continue
                    if (o.optJSONObject("album") == null) o.put("album", about)
                    val t = deezerSong(o)
                    if (t != null) found.add(t)
                }
            }
            // The public api lists nothing where Deezer is not sold, so the account's own gateway is asked then.
            if (found.isEmpty()) {
                deezerGather(
                    gateway(context, "song.getListByAlbum", JSONObject().put("alb_id", id.substring(6)).put("nb", 500)).optJSONArray("data"),
                    found
                )
            }
            return found
        }
        // A list Deezer makes for the listener, such as a daily mix, opens the same way under its own name.
        if (id.startsWith(DEEZER_SMART)) {
            val songs = gateway(
                context, "deezer.pageSmartTracklist",
                JSONObject().put("SMARTTRACKLIST_ID", id.substring(DEEZER_SMART.length)).put("start", 0).put("nb", 2000)
            ).optJSONObject("SONGS")
            deezerGather(songs?.optJSONArray("data"), found)
            return found
        }
        // A Flow is dealt a dozen songs at a time and never the same way twice: it is asked a few times and
        // the songs dealt more than once are kept once.
        if (id.startsWith(DEEZER_FLOW)) {
            val config = id.substring(DEEZER_FLOW.length)
            val who = deezerWho(context).first
            val seen = HashSet<String>()
            var failed: IOException? = null
            for (round in 0 until 4) {
                try {
                    val dealt = ArrayList<Track>()
                    deezerGather(
                        gateway(context, "radio.getUserRadio", JSONObject().put("user_id", who).put("config_id", config)).optJSONArray("data"),
                        dealt
                    )
                    for (t in dealt) if (seen.add(t.id)) found.add(t)
                } catch (e: IOException) {
                    failed = e
                }
            }
            if (found.isEmpty() && failed != null) throw failed
            return found
        }
        var start = 0
        while (start < MOST) {
            val page = gateway(context, "playlist.getSongs", JSONObject().put("playlist_id", id).put("start", start).put("nb", 2000))
            val listed = deezerGather(page.optJSONArray("data"), found)
            start += listed
            if (listed == 0 || !page.has("total") || start >= page.optLong("total")) break
        }
        return found
    }

    /** The favorite songs, newest first: the loved tracks playlist, which names every artist of a song. */
    private fun deezerSongs(context: Context): MutableList<Track> {
        val (who, lovedList) = deezerWho(context)
        if (lovedList.isNotEmpty()) return deezerList(context, lovedList)
        val found = ArrayList<Track>()
        var start = 0
        while (start < MOST) {
            val page = gateway(context, "favorite_song.getList", JSONObject().put("user_id", who).put("start", start).put("nb", 2000))
            val listed = deezerGather(page.optJSONArray("data"), found)
            start += listed
            if (listed == 0 || !page.has("total") || start >= page.optLong("total")) break
        }
        return found
    }

    /** The account's playlists, the private ones included, which the public api hides. */
    private fun deezerPlaylists(context: Context): JSONArray {
        val page = gateway(
            context, "deezer.pageProfile",
            JSONObject().put("user_id", deezerWho(context).first).put("tab", "playlists").put("nb", 2000)
        )
        val tabs = page.optJSONObject("TAB")
        val tab = tabs?.optJSONObject("playlists")
        val rows = tab?.optJSONArray("data")
        val out = JSONArray()
        if (rows != null) {
            for (i in 0 until rows.length()) {
                val o = rows.optJSONObject(i)
                val id = if (o == null) "" else first(o, "PLAYLIST_ID", "id")
                if (o == null || id.isEmpty() || id == "0") continue
                // A playlist with no picture of its own answers with a collage, which PICTURE_TYPE files under `cover`.
                val kind = first(o, "PICTURE_TYPE")
                val cover = deezerImage(if (kind.matches(LOWER_CASE)) kind else "playlist", first(o, "PLAYLIST_PICTURE", "picture").trimmed())
                out.put(
                    JSONObject().put("id", id).put("title", plain(first(o, "TITLE", "title"))).put("source", "deezer")
                        .put("owner", plain(first(o, "PARENT_USERNAME", "CREATOR_NAME")))
                        .put("artwork", if (cover.isEmpty()) "" else "server:deezer:$cover")
                )
            }
        }
        // The albums the account keeps come after its playlists, each opening as an album does.
        try {
            val albums = deezerTab(context, "albums")
            if (albums != null) {
                for (i in 0 until albums.length()) {
                    val card = deezerAlbum(albums.optJSONObject(i))
                    if (card != null) {
                        card.remove("kind")
                        out.put(card.put("album", true))
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("Sonora", "deezer albums " + e.message)
        }
        return out
    }

    /** One tab of the account's own profile page: its playlists, its albums, its artists. */
    private fun deezerTab(context: Context, tab: String): JSONArray? {
        val page = gateway(context, "deezer.pageProfile", JSONObject().put("user_id", deezerWho(context).first).put("tab", tab).put("nb", 2000))
        val tabs = page.optJSONObject("TAB")
        val held = tabs?.optJSONObject(tab)
        return held?.optJSONArray("data")
    }

    // ---- Deezer: the home page, the Flow and the stations, as crates/deezer/src/client.rs reads them ----
    /** Sets a list Deezer makes apart from a playlist: what follows is the list's own id, or a Flow's mood. */
    private const val DEEZER_SMART = "smarttracklist:"
    private const val DEEZER_FLOW = "flow:"

    /** The cards drawn here, and the layouts a page may answer them in; one left out never comes back. */
    private val DEEZER_CARDS = arrayOf("album", "artist", "channel", "flow", "playlist", "smarttracklist", "track")
    private val DEEZER_GRIDS = arrayOf(
        "grid", "grid-preview-one", "grid-preview-two", "horizontal-grid", "item-highlight", "large-card",
        "long-card-horizontal-grid", "slideshow", "small-horizontal-grid"
    )

    private fun deezerCard(id: String, title: String, owner: String, cover: String, album: Boolean): JSONObject? {
        if (id.isEmpty() || title.isEmpty()) return null
        return JSONObject().put("kind", if (album) "album" else "playlist").put("id", id).put("title", title).put("source", "deezer")
            .put("owner", owner).put("artwork", if (cover.isEmpty()) "" else "server:deezer:$cover")
    }

    private fun deezerAlbum(o: JSONObject?): JSONObject? {
        val id = if (o == null) "" else first(o, "ALB_ID", "id")
        if (o == null || !id.matches(POSITIVE)) return null
        return deezerCard("album:$id", plain(first(o, "ALB_TITLE", "title")), deezerArtists(o), deezerCover(o), true)
    }

    /** The first picture a card lists, which is where a Flow and a made list keep theirs. */
    private fun deezerPicture(item: JSONObject): String {
        val pictures = item.optJSONArray("pictures")
        val one = pictures?.optJSONObject(0) ?: return ""
        val kind = one.optString("type", "cover")
        return deezerImage(if (kind.matches(LOWER_CASE)) kind else "cover", one.optString("md5").trimmed())
    }

    /** A made list's name without the date it ends in, ` - 31.10.2026`, by which the daily mixes are told apart. */
    private fun undated(title: String): String =
        title.replaceFirst(Regex("\\s*[-–]\\s*[0-9]{1,4}[./-][0-9]{1,2}[./-][0-9]{1,4}\\s*\$"), "")

    /** One card of a page: a song to play, or a playlist, an album, a made list or a Flow to open. */
    private fun deezerItem(item: JSONObject?): JSONObject? {
        val data = item?.optJSONObject("data")
        if (item == null || data == null) return null
        when (item.optString("type")) {
            "track" -> {
                val t = deezerSong(data)
                return if (t == null) null else JSONObject().put("kind", "track").put("track", t.json())
            }
            "album" -> return deezerAlbum(data)
            "playlist" -> {
                val id = first(data, "PLAYLIST_ID", "id")
                val kind = first(data, "PICTURE_TYPE")
                if (id.isEmpty() || id == "0") return null
                return deezerCard(
                    id, plain(first(data, "TITLE", "title")), plain(first(data, "PARENT_USERNAME", "CREATOR_NAME")),
                    deezerImage(if (kind.matches(LOWER_CASE)) kind else "playlist", first(data, "PLAYLIST_PICTURE", "picture").trimmed()),
                    false
                )
            }
            "smarttracklist" -> {
                val id = first(data, "SMARTTRACKLIST_ID")
                var name = undated(first(data, "AUTO_GENERATED_TITLE"))
                if (name.isEmpty()) name = first(data, "TITLE")
                val cover = data.optJSONObject("COVER")
                val kind = if (cover == null) "" else cover.optString("TYPE", "cover")
                return if (id.isEmpty()) {
                    null
                } else {
                    deezerCard(
                        DEEZER_SMART + id, plain(if (name.isEmpty()) id else name), "Deezer",
                        if (cover == null) "" else deezerImage(if (kind.matches(LOWER_CASE)) kind else "cover", cover.optString("MD5").trimmed()),
                        false
                    )
                }
            }
            "flow" -> {
                var config = first(item, "id")
                if (config.isEmpty()) config = first(data, "id")
                var name = first(item, "title")
                if (name.isEmpty()) name = first(data, "title")
                return if (config.matches(Regex("[A-Za-z0-9_-]+"))) {
                    deezerCard(DEEZER_FLOW + config, plain(if (name.isEmpty()) "Flow" else name), "Deezer", deezerPicture(item), false)
                } else {
                    null
                }
            }
            else -> return null
        }
    }

    /**
     * Deezer's home page for the account: the Flow and its moods, the lists made for the listener and the shelves
     * Deezer picks, each in the order Deezer lays them out. An artist or a channel card is left out.
     */
    private fun deezerHome(context: Context): JSONObject {
        val support = JSONObject()
        val cards = JSONArray(DEEZER_CARDS)
        for (layout in DEEZER_GRIDS) support.put(layout, cards)
        for (layout in arrayOf("horizontal-list", "list")) support.put(layout, JSONArray().put("track"))
        support.put("filterable-grid", JSONArray().put("flow"))
        val page = gateway(
            context, "page.get",
            JSONObject().put("PAGE", "home").put("VERSION", "2.5").put("SUPPORT", support)
                .put("LANG", if (Locale.getDefault().language.matches(Regex("[a-z]{2}"))) Locale.getDefault().language else "en")
        )
        val listed = page.optJSONArray("sections")
        val sections = JSONArray()
        val quick = JSONArray()
        val fallback = plain(first(page, "title"))
        if (listed != null) {
            for (s in 0 until listed.length()) {
                val shelf = listed.optJSONObject(s)
                val items = shelf?.optJSONArray("items")
                val made = JSONArray()
                if (items != null) {
                    for (i in 0 until items.length()) {
                        if (made.length() >= 30) break
                        val card = deezerItem(items.optJSONObject(i)) ?: continue
                        made.put(card)
                        if (card.optString("kind") == "track" && quick.length() < 12) quick.put(card.getJSONObject("track"))
                    }
                }
                var title = plain(first(shelf ?: JSONObject(), "title"))
                if (title.isEmpty()) title = if (fallback.isEmpty()) "Deezer" else fallback
                if (made.length() > 0) sections.put(section(title, made))
            }
        }
        if (sections.length() == 0) throw IOException("home")
        return JSONObject().put("sections", sections).put("quick_picks", quick)
    }

    /** The artists the account follows, each with the id its own page opens by. */
    @JvmStatic
    @Throws(Exception::class)
    fun deezerFollowed(context: Context): JSONArray {
        val rows = deezerTab(context, "artists")
        val out = JSONArray()
        if (rows != null) {
            for (i in 0 until rows.length()) {
                val o = rows.optJSONObject(i)
                val id = if (o == null) "" else first(o, "ART_ID", "id")
                val name = if (o == null) "" else plain(first(o, "ART_NAME", "name")).trimmed()
                if (o == null || !id.matches(POSITIVE) || name.isEmpty()) continue
                val picture = deezerImage("artist", first(o, "ART_PICTURE", "picture").trimmed())
                out.put(
                    JSONObject().put("id", id).put("name", name).put("source", "deezer").put("detail", "")
                        .put("artwork", if (picture.isEmpty()) "" else "server:deezer:$picture")
                )
            }
        }
        return out
    }

    /** A service's home page for its account. */
    @JvmStatic
    @Throws(Exception::class)
    fun home(context: Context, kind: String): JSONObject = if (kind == "deezer") deezerHome(context) else home(context)

    /** More songs like `id`, as Deezer's own mix for the song lists them. Empty for a song Deezer has no mix for. */
    @JvmStatic
    @Throws(Exception::class)
    fun deezerRadio(context: Context, id: String): MutableList<Track> {
        val found = ArrayList<Track>()
        if (!id.matches(DIGITS)) return found
        try {
            deezerGather(
                gateway(context, "song.getSearchTrackMix", JSONObject().put("SNG_ID", id).put("start", 0).put("nb", 25)).optJSONArray("data"),
                found
            )
        } catch (none: IOException) {
            if ("refused" != none.message) throw none
        }
        found.removeIf { t -> t.id == id }
        return found
    }

    // ---- Deezer: a whole song, as crates/deezer/src/client.rs and decrypt.rs open one -----------------
    /** Where a whole song is, the key its enciphered blocks are undone with, and what it is served as. */
    class DeezerStream(@JvmField var url: String, @JvmField var format: String, @JvmField var key: ByteArray) {
        @JvmField
        var gain: Double = Double.NaN
    }

    private const val DEEZER_MEDIA = "https://media.deezer.com/v1/get_url"

    /** The formats Deezer serves, best first. The plan decides which of them the account's license covers. */
    private val DEEZER_FORMATS = arrayOf("FLAC_24", "FLAC", "MP3_320", "MP3_128")

    /** The one format a song the listener uploaded is served as. */
    private const val DEEZER_UPLOAD = "MP3_MISC"

    /** A page of Deezer's web player; the script it names carries the secret every song's key is made from. */
    private const val DEEZER_PLAYER = "https://www.deezer.com/en/channels/explore/"

    /** What a rightly put together secret hashes to, and the last one that did, for when the script changes. */
    private const val DEEZER_SECRET_MD5 = "7ebf40da848f4a0fb3cc56ddbe6c2d09"
    private val DEEZER_SECRET_KNOWN = "g4el58wc0zvf9na1".toByteArray(StandardCharsets.US_ASCII)

    @Volatile
    private var deezerSecret: ByteArray? = null

    private fun hex(bytes: ByteArray): String {
        val out = StringBuilder()
        for (b in bytes) out.append(String.format(Locale.ROOT, "%02x", b.toInt() and 0xff))
        return out.toString()
    }

    private fun md5(bytes: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(bytes)

    /** One half of the secret: eight bytes written `0xNN%2C…` from `first` to `last`, read back to front. */
    @JvmStatic
    fun deezerHalf(source: String, first: Int, last: Int): ByteArray? {
        val needle = String.format(Locale.ROOT, "0x%02x%%2C", first)
        val end = String.format(Locale.ROOT, "0x%02x", last)
        var at = source.indexOf(needle)
        while (at >= 0) {
            var stop = source.indexOf(end, at)
            if (stop < 0) return null
            stop += end.length
            // A run too long to be eight bytes, or one that is not eight pieces, is passed over and the next looked for.
            if (stop - at <= 8 * 7) {
                val parts = source.substring(at, stop).pieces("%2C")
                if (parts.size == 8) {
                    val half = ByteArray(8)
                    var read = true
                    var i = 0
                    while (i < 8 && read) {
                        if (!parts[i].matches(Regex("0x[0-9a-fA-F]{1,2}"))) {
                            read = false
                        } else {
                            half[7 - i] = parts[i].substring(2).toInt(16).toByte()
                        }
                        i++
                    }
                    if (read) return half
                }
            }
            at = source.indexOf(needle, at + needle.length)
        }
        return null
    }

    /** The secret, read once from the web player's script. A script it cannot be read from leaves the last known one. */
    private fun deezerSecret(): ByteArray {
        val known = deezerSecret
        if (known != null) return known
        try {
            val page = call(DEEZER_PLAYER, null, mapOf("User-Agent" to FIREFOX)).text
            var script: String? = null
            val named = Pattern.compile("https://[^\"'\\s]*app-web[^\"'\\s]*\\.js").matcher(page)
            if (named.find()) script = named.group()
            if (script == null || !from(script, "dzcdn.net", "deezer.com")) throw IOException("no script")
            val source = call(script, null, mapOf("User-Agent" to FIREFOX)).text
            val one = deezerHalf(source, 0x61, 0x67)
            val two = deezerHalf(source, 0x31, 0x34)
            if (one == null || two == null) throw IOException("no halves")
            val secret = ByteArray(16)
            for (i in 0 until 8) {
                secret[i * 2] = one[i]
                secret[i * 2 + 1] = two[i]
            }
            if (hex(md5(secret)) != DEEZER_SECRET_MD5) throw IOException("not the secret")
            deezerSecret = secret
            return secret
        } catch (e: Exception) {
            Log.w("Sonora", "deezer stream secret not read, the last known one is used")
            deezerSecret = DEEZER_SECRET_KNOWN
            return DEEZER_SECRET_KNOWN
        }
    }

    /** One song's key: the two halves of its id's MD5 in hex, each against the other and against the secret. */
    @JvmStatic
    @Throws(Exception::class)
    fun deezerKey(id: String, secret: ByteArray): ByteArray {
        val hash = hex(md5(id.toByteArray(StandardCharsets.UTF_8))).toByteArray(StandardCharsets.US_ASCII)
        val key = ByteArray(16)
        for (i in 0 until 16) key[i] = (hash[i].toInt() xor hash[i + 16].toInt() xor secret[i].toInt()).toByte()
        return key
    }

    /** One ask for the song's address in one format. Null when the account's license does not cover that format. */
    private fun deezerAddress(token: String, format: String): String? {
        val held = synchronized(DEEZER) { license }
        val ask = JSONObject().put("license_token", held)
            .put(
                "media",
                JSONArray().put(
                    JSONObject().put("type", "FULL")
                        .put("formats", JSONArray().put(JSONObject().put("cipher", "BF_CBC_STRIPE").put("format", format)))
                )
            )
            .put("track_tokens", JSONArray().put(token))
        val got = call(
            DEEZER_MEDIA, ask.toString(),
            mapOf("User-Agent" to FIREFOX, "Content-Type" to "application/json", "Accept" to "application/json")
        )
        val data = JSONObject(got.text).optJSONArray("data")
        val entry = data?.optJSONObject(0) ?: return null
        val errors = entry.optJSONArray("errors")
        if (errors != null && errors.length() > 0) return null
        val media = entry.optJSONArray("media")
        val first = media?.optJSONObject(0)
        val sources = first?.optJSONArray("sources")
        val source = sources?.optJSONObject(0)
        val url = if (source == null) "" else source.optString("url")
        return if (url.startsWith("https://") && from(url, "dzcdn.net", "deezer.com")) url else null
    }

    /**
     * Where the whole song is, at the quality asked for or the best below it the account may have. Throws
     * "no_stream" when Deezer gives the account none, as for a plan or a country the song is not offered to.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun deezerStream(context: Context, id: String, quality: String): DeezerStream {
        if (!id.matches(Regex("-?\\d+"))) throw IOException("no_stream")
        var data = gateway(context, "song.getData", JSONObject().put("SNG_ID", id))
        // A song this country may not hear comes with another release of it that it may, and that one plays.
        val other = data.optJSONObject("FALLBACK")
        if (other != null && other.length() > 0) data = other
        val effective = first(data, "SNG_ID")
        val token = data.optString("TRACK_TOKEN")
        if (effective.isEmpty() || token.isEmpty()) throw IOException("no_stream")
        synchronized(DEEZER) { if (license.isEmpty()) refresh(context) }
        val from = when (quality) {
            "hires" -> 0
            "high" -> 2
            "normal", "low" -> 3
            else -> 1
        }
        val formats = if (effective.startsWith("-")) arrayOf(DEEZER_UPLOAD) else DEEZER_FORMATS.copyOfRange(from, DEEZER_FORMATS.size)
        for (format in formats) {
            val url = deezerAddress(token, format) ?: continue
            val found = DeezerStream(url, format, deezerKey(effective, deezerSecret()))
            try {
                found.gain = first(data, "GAIN").toDouble()
            } catch (unmeasured: NumberFormatException) {
            }
            return found
        }
        throw IOException("no_stream")
    }

    /** The 30-second preview Deezer serves to everyone, which plays when the whole song cannot be had. */
    private fun deezerPreview(context: Context, id: String): String? {
        // A song the listener uploaded has a negative id and no preview.
        if (!id.matches(DIGITS)) return null
        try {
            val url = deezerPublic("/track/$id").optString("preview")
            if (url.isNotEmpty()) return url
        } catch (unavailable: IOException) {
        }
        val media = gateway(context, "song.getData", JSONObject().put("SNG_ID", id)).optJSONArray("MEDIA")
        if (media != null) {
            for (i in 0 until media.length()) {
                val one = media.optJSONObject(i)
                if (one != null && one.optString("TYPE") == "preview" && one.optString("HREF").isNotEmpty()) return one.optString("HREF")
            }
        }
        return null
    }

    // ---- Deezer: what it says about a song ---------------------------------------------------------
    private val DEEZER_AI: MutableMap<String, Boolean> = ConcurrentHashMap()
    private val DEEZER_ALBUM: MutableMap<String, String> = ConcurrentHashMap()

    /** A short-lived token for Deezer's newer hosts: the account's when it is signed in, a visitor's otherwise. */
    private fun deezerJwt(context: Context): String {
        var kept = synchronized(DEEZER) { arl }
        if (kept == null) {
            try {
                kept = WebAccount.kept(context, "deezer")
            } catch (ignored: Exception) {
            }
        }
        if (kept != null) {
            try {
                val got = call(
                    "https://auth.deezer.com/login/arl?jo=p&rto=c&i=c", "",
                    mapOf("Cookie" to "arl=$kept", "Accept" to "application/json", "User-Agent" to FIREFOX)
                )
                val jwt = if (got.code < 400) JSONObject(got.text).optString("jwt") else ""
                if (jwt.isNotEmpty()) return jwt
            } catch (e: Exception) {
                Log.d("Sonora", "deezer token " + e.message)
            }
        }
        val got = call(
            "https://auth.deezer.com/login/anonymous?jo=p&rto=c&i=c", null,
            mapOf("Accept" to "application/json", "User-Agent" to FIREFOX)
        )
        if (got.code >= 400) throw IOException("HTTP " + got.code)
        val jwt = JSONObject(got.text).optString("jwt")
        if (jwt.isEmpty()) throw IOException("no_token")
        return jwt
    }

    /** Asks which albums Deezer marks "AI-generated content". Deezer marks albums rather than songs; an answer is kept for the session. */
    private fun deezerAskAlbums(context: Context, albums: Collection<String>) {
        val unknown = ArrayList<String>()
        for (id in albums) if (id.matches(DIGITS) && !DEEZER_AI.containsKey(id) && !unknown.contains(id)) unknown.add(id)
        if (unknown.isEmpty()) return
        val jwt = deezerJwt(context)
        var from = 0
        while (from < unknown.size) {
            val batch = unknown.subList(from, Math.min(unknown.size, from + 50))
            val fields = StringBuilder()
            for (i in batch.indices) {
                fields.append("a").append(i).append(": album(albumId: \"").append(batch[i]).append("\") { hasIdentifiedAIContent } ")
            }
            val got = call(
                "https://pipe.deezer.com/api",
                JSONObject().put("query", "query { $fields}").put("variables", JSONObject()).toString(),
                mapOf(
                    "Authorization" to "Bearer $jwt", "Origin" to "https://www.deezer.com",
                    "Content-Type" to "application/json", "User-Agent" to FIREFOX
                )
            )
            if (got.code >= 400) throw IOException("HTTP " + got.code)
            // An album Deezer does not know comes back as an error of its own, beside the answers for the rest.
            val data = JSONObject(got.text).optJSONObject("data")
            if (data != null) {
                for (i in batch.indices) {
                    val one = data.optJSONObject("a$i")
                    if (one != null && one.opt("hasIdentifiedAIContent") is Boolean) DEEZER_AI[batch[i]] = one.optBoolean("hasIdentifiedAIContent")
                }
            }
            from += 50
        }
    }

    /** The songs among these that are on an album Deezer marks as holding AI-generated content. */
    @JvmStatic
    @Throws(Exception::class)
    fun deezerMadeByAi(context: Context, ids: List<String>): MutableSet<String> {
        val lost = ArrayList<String>()
        for (id in ids) if (id.matches(DIGITS) && !DEEZER_ALBUM.containsKey(id)) lost.add(id)
        var from = 0
        while (from < lost.size) {
            val batch = lost.subList(from, Math.min(lost.size, from + 200))
            val rows = gateway(context, "song.getListData", JSONObject().put("sng_ids", JSONArray(batch))).optJSONArray("data")
            if (rows != null) {
                for (i in 0 until rows.length()) {
                    val o = rows.optJSONObject(i)
                    if (o != null && first(o, "SNG_ID").isNotEmpty()) DEEZER_ALBUM[first(o, "SNG_ID")] = first(o, "ALB_ID")
                }
            }
            for (id in batch) DEEZER_ALBUM.putIfAbsent(id, "") // A song the gateway does not answer for is not asked about again.
            from += 200
        }
        val albums = LinkedHashSet<String>()
        for (id in ids) {
            val album = DEEZER_ALBUM[id]
            if (album != null && album.isNotEmpty()) albums.add(album)
        }
        deezerAskAlbums(context, albums)
        val marked = HashSet<String>()
        for (id in ids) {
            val album = DEEZER_ALBUM[id]
            if (album != null && DEEZER_AI[album] == true) marked.add(id)
        }
        return marked
    }

    /**
     * What Deezer itself says about a song: its credits by role, as {section, name, role}, and the facts of its
     * release. The credits are empty when Deezer names nobody beyond the main artists.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun deezerAbout(context: Context, id: String): JSONObject {
        val data = gateway(context, "song.getData", JSONObject().put("SNG_ID", id))
        val contributors = data.optJSONObject("SNG_CONTRIBUTORS")
        val album = first(data, "ALB_ID")
        if (album.isNotEmpty() && album != "0") DEEZER_ALBUM[id] = album
        val main = ArrayList<String>()
        val artists = ArrayList<String>()
        for (key in arrayOf("main_artist", "mainartist")) {
            val names = contributors?.optJSONArray(key) ?: continue
            for (i in 0 until names.length()) {
                if (names.optString(i).trimmed().isNotEmpty()) main.add(plain(names.optString(i).trimmed()))
            }
        }
        val listed = data.optJSONArray("ARTISTS")
        if (listed != null) {
            for (i in 0 until listed.length()) {
                val one = listed.optJSONObject(i)
                val name = if (one == null) "" else plain(first(one, "ART_NAME")).trimmed()
                if (name.isNotEmpty()) artists.add(name)
            }
        }
        if (artists.isEmpty() && plain(first(data, "ART_NAME")).trimmed().isNotEmpty()) artists.add(plain(first(data, "ART_NAME")).trimmed())
        val others = JSONArray()
        if (contributors != null) {
            for (key in contributors.keys()) {
                if (key == "main_artist" || key == "mainartist") continue
                // Deezer keys its roles by their DDEX codes, save for a few of its own.
                val named: String? = Ddex.role(key)
                val role = when {
                    key == "author" -> "Lyricist"
                    key == "artist" -> "Performer"
                    key == "featuring" || key == "featured_artist" -> "Featured artist"
                    named != null -> named
                    key.isEmpty() -> key
                    else -> Character.toUpperCase(key[0]) + key.substring(1).replace('_', ' ')
                }
                val section = when {
                    key == "author" -> "writing"
                    key == "artist" || key.startsWith("featur") -> "performance"
                    else -> Ddex.section(key)
                }
                val names = contributors.optJSONArray(key) ?: continue
                for (i in 0 until names.length()) {
                    val name = plain(names.optString(i).trimmed())
                    if (name.isEmpty()) continue
                    // Its plain artists repeat the song's own, once by name and once as the joined line.
                    if (key == "artist") {
                        var own = name.equals(artists.joinToString(", "), ignoreCase = true)
                        for (artist in artists) if (artist.equals(name, ignoreCase = true)) own = true
                        if (own) continue
                    }
                    others.put(JSONObject().put("section", section).put("name", name).put("role", role))
                }
            }
        }
        val credits = JSONArray()
        if (others.length() > 0) {
            // Only those Deezer lists as main artists are credited as one; the rest are guests.
            for (artist in artists) {
                var leads = main.isEmpty()
                for (name in main) if (name.equals(artist, ignoreCase = true)) leads = true
                credits.put(
                    JSONObject().put("section", "performance").put("name", artist).put("role", if (leads) "Main artist" else "Featured artist")
                )
            }
            for (i in 0 until others.length()) credits.put(others.get(i))
        }
        var released = first(data, "PHYSICAL_RELEASE_DATE", "DIGITAL_RELEASE_DATE")
        if (!released.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) || released.startsWith("0000")) released = ""
        val track = first(data, "TRACK_NUMBER")
        val disc = first(data, "DISK_NUMBER")
        val gain = first(data, "GAIN")
        val isrc = first(data, "ISRC").trimmed()
        return JSONObject().put("credits", credits).put("released", released)
            .put("isrc", if (isrc.matches(Regex("[A-Za-z0-9-]{8,15}"))) isrc else "")
            .put("track", if (track.matches(Regex("[1-9]\\d{0,3}"))) track else "")
            .put("disc", if (disc.matches(Regex("[1-9]\\d{0,2}"))) disc else "")
            .put("loudness", if (gain.matches(Regex("-?\\d+(\\.\\d+)?")) && gain.toDouble() != 0.0) gain else "")
            .put("explicit", truthy(data.opt("EXPLICIT_LYRICS")))
    }

    // ---- Apple Music -------------------------------------------------------------------------------
    // The web player's api. It takes two tokens: the account's own, kept from the sign-in, and the public one
    // the web player itself carries, read from its page as the desktop reads it.
    private const val APPLE_API = "https://amp-api.music.apple.com/v1"
    private const val APPLE_PAGE = "https://music.apple.com"
    private val APPLE = Any()
    private val JWT = Pattern.compile("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")
    private val BUNDLE = Pattern.compile("/assets/index[^\"'/\\s<>]*\\.js")
    private var bearer: String? = null
    private var member: String? = null
    private var storefront: String? = null

    private fun jwt(body: String): String? {
        val found = JWT.matcher(body)
        while (found.find()) if (found.group().length >= 100) return found.group()
        return null
    }

    private fun readBearer(): String {
        val headers = mapOf("User-Agent" to SAFARI)
        val page = call("$APPLE_PAGE/", null, headers)
        if (page.code >= 400) throw IOException("HTTP " + page.code)
        jwt(page.text)?.let { return it }
        val bundle = BUNDLE.matcher(page.text)
        if (!bundle.find()) throw IOException("no_bundle")
        val script = call(APPLE_PAGE + bundle.group(), null, headers)
        if (script.code >= 400) throw IOException("HTTP " + script.code)
        return jwt(script.text) ?: throw IOException("no_bearer")
    }

    /** The web player's public token and the account's own, in that order. */
    private fun appleTokens(context: Context): Pair<String, String> {
        synchronized(APPLE) {
            var account = member
            if (account == null) {
                account = WebAccount.kept(context, "applemusic")
                member = account
            }
            if (account == null) throw IOException("signed_out")
            var token = bearer
            if (token == null) {
                token = readBearer()
                bearer = token
            }
            return Pair(token, account)
        }
    }

    private fun apple(context: Context, path: String): JSONObject {
        var attempt = 0
        while (true) {
            val (token, account) = appleTokens(context)
            val headers = HashMap<String, String>()
            headers["Authorization"] = "Bearer $token"
            headers["Music-User-Token"] = account
            headers["Origin"] = APPLE_PAGE
            headers["Referer"] = "$APPLE_PAGE/"
            headers["User-Agent"] = SAFARI
            headers["Accept"] = "application/json"
            val got = call(APPLE_API + path, null, headers)
            // A public token Apple has stopped taking is read off the page again, once.
            if (got.code == 401 && attempt == 0) {
                synchronized(APPLE) { if (token == bearer) bearer = null }
                attempt++
                continue
            }
            if (got.code == 401 || got.code == 403) throw IOException("rejected")
            if (got.code == 404) throw IOException("missing")
            if ((got.code == 429 || got.code >= 500) && attempt < 3) {
                Thread.sleep(400L shl attempt)
                attempt++
                continue
            }
            if (got.code >= 400) throw IOException("HTTP " + got.code)
            return JSONObject(got.text)
        }
    }

    /** A change to the account, sent once: a write is never repeated on its own. Answers what Apple said, which for most changes is nothing. */
    private fun appleWrite(context: Context, method: String, path: String, body: String? = null): String {
        var attempt = 0
        while (true) {
            val (token, account) = appleTokens(context)
            val headers = HashMap<String, String>()
            headers["Authorization"] = "Bearer $token"
            headers["Music-User-Token"] = account
            headers["Origin"] = APPLE_PAGE
            headers["Referer"] = "$APPLE_PAGE/"
            headers["User-Agent"] = SAFARI
            headers["Accept"] = "application/json"
            if (body != null) headers["Content-Type"] = "application/json"
            val got = call(method, APPLE_API + path, body, headers)
            // A public token Apple has stopped taking is read off the page again, once.
            if (got.code == 401 && attempt == 0) {
                synchronized(APPLE) { if (token == bearer) bearer = null }
                attempt++
                continue
            }
            if (got.code == 401 || got.code == 403) throw IOException("rejected")
            if (got.code == 404) throw IOException("missing")
            if (got.code >= 400) throw IOException("HTTP " + got.code)
            return got.text
        }
    }

    /**
     * Makes a song a favorite on its service, or no longer one, as the desktop does. Deezer keeps favorites in the
     * profile's loved songs. Apple Music stars the song, and a catalog song is added to the library first, as Apple
     * Music itself does when its Add Favorite Songs setting is on; taking the star away leaves the library alone.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun favorite(context: Context, track: Track, on: Boolean) {
        if (track.source == "deezer") {
            gateway(context, if (on) "favorite_song.add" else "favorite_song.remove", JSONObject().put("SNG_ID", track.id))
            return
        }
        val own = mine(track.id)
        if (on && !own) appleWrite(context, "POST", "/me/library?" + enc("ids[songs]") + "=" + enc(track.id))
        appleWrite(
            context, if (on) "POST" else "DELETE",
            "/me/favorites?" + enc(if (own) "ids[library-songs]" else "ids[songs]") + "=" + enc(track.id)
        )
    }

    // ---- Playlists of the account, changed as the desktop changes them -------------------------------
    /** A Deezer call whose results may be a bare id rather than an object. */
    private fun gatewayAny(context: Context, method: String, body: JSONObject?): Any? {
        synchronized(DEEZER) {
            if (form.isEmpty()) open(context)
            return try {
                gatewayRaw(context, method, form, body)
            } catch (refused: IOException) {
                if ("refused" != refused.message) throw refused
                refresh(context)
                gatewayRaw(context, method, form, body)
            }
        }
    }

    private fun deezerRows(track: Track): JSONArray = JSONArray().put(JSONArray().put(track.id).put(0))

    private fun appleRef(track: Track): JSONObject =
        JSONObject().put("id", track.id).put("type", if (mine(track.id)) "library-songs" else "songs")

    /** A new playlist holding `first`, made in one request so nothing has to be added to a playlist a moment old. */
    @JvmStatic
    @Throws(Exception::class)
    fun createPlaylist(context: Context, kind: String, name: String, first: Track?): JSONObject {
        var id = ""
        if (kind == "deezer") {
            val made = gatewayAny(
                context, "playlist.create",
                JSONObject().put("title", name).put("status", 0).put("description", "")
                    .put("songs", if (first == null) JSONArray() else deezerRows(first))
            )
            if (made is JSONObject) {
                id = first(made, "PLAYLIST_ID", "id")
            } else if (made is String || made is Number) {
                id = made.toString()
            }
        } else {
            val asked = JSONObject().put("attributes", JSONObject().put("name", name))
            if (first != null) {
                asked.put("relationships", JSONObject().put("tracks", JSONObject().put("data", JSONArray().put(appleRef(first)))))
            }
            val known = HashSet<String>()
            for (before in Playlists.of(context, "applemusic")) known.add(before.optString("id"))
            val row = try {
                appleFirst(JSONObject(appleWrite(context, "POST", "/me/library/playlists", asked.toString())))
            } catch (unreadable: JSONException) {
                null
            }
            if (row != null) id = row.optString("id")
            // Apple can answer a new playlist without naming it: it is then the one of that name the list did not hold before.
            if (id.isEmpty()) {
                val now = applePlaylists(context)
                var matches = 0
                var found = ""
                for (i in 0 until now.length()) {
                    val o = now.optJSONObject(i)
                    if (o != null && name == o.optString("title") && !known.contains(o.optString("id"))) {
                        found = o.optString("id")
                        matches++
                    }
                }
                if (matches == 1) id = found
            }
        }
        if (id.isEmpty() || id == "0") throw IOException("not_made")
        return JSONObject().put("id", id).put("title", name).put("source", kind).put("owner", "").put("artwork", "")
    }

    @JvmStatic
    @Throws(Exception::class)
    fun playlistAdd(context: Context, kind: String, id: String, track: Track) {
        if (kind == "deezer") {
            gateway(context, "playlist.addSongs", JSONObject().put("playlist_id", id).put("songs", deezerRows(track)))
            return
        }
        appleWrite(
            context, "POST", "/me/library/playlists/" + enc(id) + "/tracks",
            JSONObject().put("data", JSONArray().put(appleRef(track))).toString()
        )
    }

    /**
     * Takes a song out of a playlist. Apple wants the playlist's own row id rather than the song's, so the playlist
     * is read first to find which row carries the song; a row matches on its reporting id too, which is the id a
     * song Apple delivered again is listed under.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun playlistRemove(context: Context, kind: String, id: String, track: Track) {
        if (kind == "deezer") {
            gateway(context, "playlist.deleteSongs", JSONObject().put("playlist_id", id).put("songs", deezerRows(track)))
            return
        }
        var row = ""
        var start = 0
        while (start < 5000 && row.isEmpty()) {
            val page = try {
                apple(context, "/me/library/playlists/" + enc(id) + "/tracks?limit=100&offset=" + start)
            } catch (e: IOException) {
                if ("missing" == e.message) break
                throw e
            }
            val rows = page.optJSONArray("data")
            if (rows != null) {
                for (i in 0 until rows.length()) {
                    if (row.isNotEmpty()) break
                    val o = rows.optJSONObject(i)
                    val a = o?.optJSONObject("attributes")
                    val params = a?.optJSONObject("playParams")
                    if (o == null) continue
                    if (track.id == o.optString("id") || params != null && (track.id == params.optString("catalogId") ||
                            track.id == params.optString("reportingId") || track.id == params.optString("id"))
                    ) {
                        row = o.optString("id")
                    }
                }
            }
            if (rows == null || rows.length() == 0 || !page.has("next")) break
            start += 100
        }
        if (row.isEmpty()) throw IOException("not_in_playlist")
        appleWrite(
            context, "DELETE",
            "/me/library/playlists/" + enc(id) + "/tracks?" + enc("ids[library-songs]") + "=" + enc(row) + "&mode=all"
        )
    }

    @JvmStatic
    @Throws(Exception::class)
    fun playlistRename(context: Context, kind: String, id: String, name: String) {
        if (kind == "deezer") {
            gateway(context, "playlist.update", JSONObject().put("playlist_id", id).put("title", name))
            return
        }
        appleWrite(
            context, "PATCH", "/me/library/playlists/" + enc(id),
            JSONObject().put("attributes", JSONObject().put("name", name)).toString()
        )
    }

    @JvmStatic
    @Throws(Exception::class)
    fun playlistDelete(context: Context, kind: String, id: String) {
        if (kind == "deezer") {
            gateway(context, "playlist.delete", JSONObject().put("playlist_id", id))
            return
        }
        appleWrite(context, "DELETE", "/me/library/playlists/" + enc(id))
    }

    private fun appleFirst(answer: JSONObject): JSONObject? {
        val data = answer.optJSONArray("data")
        return data?.optJSONObject(0)
    }

    private fun storefront(context: Context): String {
        synchronized(APPLE) { storefront?.let { return it } }
        val row = appleFirst(apple(context, "/me/storefront"))
        val id = if (row == null) "" else row.optString("id")
        if (!id.matches(Regex("[a-z]{2}"))) throw IOException("no_storefront")
        synchronized(APPLE) { storefront = id }
        return id
    }

    /** A library id, as against a catalog one: Apple prefixes its library ids with a letter and a dot. */
    private fun mine(id: String): Boolean = id.length > 2 && id[1] == '.' && "ilrp".indexOf(id[0]) >= 0

    private fun appleCover(attributes: JSONObject): String {
        val art = attributes.optJSONObject("artwork")
        val url = if (art == null) "" else art.optString("url").replace("{w}", "600").replace("{h}", "600").replace("{f}", "jpg").replace("{c}", "")
        return if (from(url, "mzstatic.com", "apple.com")) url else ""
    }

    /** One song, from the library or the catalog. A library song is kept by its catalog id when it has one. */
    private fun appleSong(o: JSONObject): Track? {
        val type = o.optString("type")
        val id = o.optString("id")
        val a = o.optJSONObject("attributes")
        if (a == null || id.isEmpty() || !(type == "songs" || type == "library-songs")) return null
        val params = a.optJSONObject("playParams")
        val catalog = if (params == null) "" else params.optString("catalogId")
        val t = Track(
            if (catalog.isEmpty()) id else catalog, a.optString("name"), a.optString("artistName"), a.optString("albumName"),
            "applemusic", a.optLong("durationInMillis"), appleCover(a)
        )
        try {
            t.added = Instant.parse(a.optString("dateAdded")).toEpochMilli()
        } catch (undated: Exception) {
        }
        return if (t.title.isEmpty()) null else t
    }

    private fun appleGather(rows: JSONArray?, into: MutableList<Track>): Int {
        if (rows == null) return 0
        for (i in 0 until rows.length()) {
            val o = rows.optJSONObject(i)
            val t = if (o == null) null else appleSong(o)
            if (t != null) into.add(t)
        }
        return rows.length()
    }

    /** Walks a listing a hundred rows at a time until Apple names no next page. */
    private fun appleWalk(context: Context, path: String): MutableList<Track> {
        val found = ArrayList<Track>()
        for (start in 0 until MOST step 100) {
            val page = apple(context, path + (if (path.indexOf('?') < 0) "?" else "&") + "limit=100&offset=" + start)
            if (appleGather(page.optJSONArray("data"), found) == 0 || !page.has("next")) break
        }
        return found
    }

    /** The library's songs, newest first. */
    private fun appleSongs(context: Context): MutableList<Track> {
        val once = LinkedHashMap<String, Track>()
        for (t in appleWalk(context, "/me/library/songs?sort=-dateAdded")) once.putIfAbsent(t.id, t)
        return ArrayList(once.values)
    }

    private fun applePlaylists(context: Context): JSONArray {
        val out = JSONArray()
        for (start in 0 until 5000 step 100) {
            val page = apple(context, "/me/library/playlists?limit=100&offset=$start")
            val rows = page.optJSONArray("data")
            if (rows != null) {
                for (i in 0 until rows.length()) {
                    val o = rows.optJSONObject(i)
                    val a = o?.optJSONObject("attributes")
                    if (o == null || a == null || o.optString("id").isEmpty() || o.optString("type") != "library-playlists") continue
                    val cover = appleCover(a)
                    out.put(
                        JSONObject().put("id", o.optString("id")).put("title", a.optString("name")).put("source", "applemusic")
                            .put("owner", "").put("artwork", if (cover.isEmpty()) "" else "server:applemusic:$cover")
                    )
                }
            }
            if (rows == null || rows.length() == 0 || !page.has("next")) break
        }
        return out
    }

    private fun appleList(context: Context, id: String): MutableList<Track> {
        // An empty playlist has no tracks to list, which Apple answers as not found.
        // An album from the home page or a link is listed the same way, named with `album:` before its id.
        if (id.startsWith("album:")) {
            val album = id.substring(6)
            return appleWalk(
                context,
                if (mine(album)) "/me/library/albums/" + enc(album) + "/tracks"
                else "/catalog/" + storefront(context) + "/albums/" + enc(album) + "/tracks"
            )
        }
        try {
            return appleWalk(
                context,
                if (mine(id)) "/me/library/playlists/" + enc(id) + "/tracks"
                else "/catalog/" + storefront(context) + "/playlists/" + enc(id) + "/tracks"
            )
        } catch (e: IOException) {
            if ("missing" == e.message) return ArrayList()
            throw e
        }
    }

    private fun applePreview(context: Context, id: String): String? {
        val song: JSONObject?
        try {
            if (mine(id)) {
                val own = appleFirst(apple(context, "/me/library/songs/" + enc(id) + "?include=catalog"))
                val links = own?.optJSONObject("relationships")
                val catalog = links?.optJSONObject("catalog")
                song = if (catalog == null) null else appleFirst(catalog)
            } else {
                song = appleFirst(apple(context, "/catalog/" + storefront(context) + "/songs/" + enc(id)))
            }
        } catch (e: IOException) {
            if ("missing" == e.message) return null
            throw e
        }
        val a = song?.optJSONObject("attributes")
        val previews = a?.optJSONArray("previews")
        val one = previews?.optJSONObject(0)
        return if (one == null || one.optString("url").isEmpty()) null else one.optString("url")
    }

    // ---- Apple Music, a whole song -------------------------------------------------------------------
    // The web player's own playback lookup and license exchange, as the desktop makes them. The license goes to
    // the phone's Widevine through Android's DRM framework; this class only carries the two messages.
    private const val PLAYBACK = "https://play.music.apple.com/WebObjects/MZPlay.woa/wa/webPlayback"
    const val LICENSE = "https://play.itunes.apple.com/WebObjects/MZPlay.woa/wa/acquireWebPlaybackLicense"
    private const val WIDEVINE = "urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"

    /** Where a whole song plays from: `hls` is a protected song's playlist, made ready for the player; `plain` is an unprotected upload. */
    class Whole(@JvmField var member: String) {
        @JvmField
        var hls: String? = null

        @JvmField
        var plain: String? = null

        @JvmField
        var keyUri: String = ""

        @JvmField
        var song: String = ""

        @JvmField
        var library: Boolean = false
    }

    private fun applePlay(context: Context, url: String, body: JSONObject): JSONObject {
        var attempt = 0
        while (true) {
            val (token, account) = appleTokens(context)
            val headers = HashMap<String, String>()
            headers["Authorization"] = "Bearer $token"
            headers["x-apple-music-user-token"] = account
            headers["Origin"] = APPLE_PAGE
            headers["Referer"] = "$APPLE_PAGE/"
            headers["User-Agent"] = SAFARI
            headers["Content-Type"] = "application/json"
            headers["Accept"] = "application/json"
            val got = call(url, body.toString(), headers)
            if (got.code == 401 && attempt == 0) {
                synchronized(APPLE) { if (token == bearer) bearer = null }
                attempt++
                continue
            }
            if (got.code == 401 || got.code == 403) throw IOException("rejected")
            if (got.code >= 400) throw IOException("HTTP " + got.code)
            return JSONObject(got.text)
        }
    }

    /** The attributes of one playlist tag, in order: a value may be quoted and hold commas. */
    private fun attributes(line: String): Map<String, String> {
        val found = LinkedHashMap<String, String>()
        var rest = line
        while (rest.isNotEmpty()) {
            val sign = rest.indexOf('=')
            if (sign < 0) break
            val name = rest.substring(0, sign).trimmed()
            var tail = rest.substring(sign + 1)
            val value: String
            if (tail.startsWith("\"")) {
                val close = tail.indexOf('"', 1)
                if (close < 0) {
                    value = tail.substring(1)
                    tail = ""
                } else {
                    value = tail.substring(1, close)
                    tail = tail.substring(close + 1)
                    if (tail.startsWith(",")) tail = tail.substring(1)
                }
            } else {
                val comma = tail.indexOf(',')
                if (comma < 0) {
                    value = tail
                    tail = ""
                } else {
                    value = tail.substring(0, comma)
                    tail = tail.substring(comma + 1)
                }
            }
            found[name] = value
            rest = tail
        }
        return found
    }

    private fun absolute(url: String, base: String): String {
        val whole = if (url.startsWith("https://") || url.startsWith("http://")) url else base.substring(0, base.lastIndexOf('/') + 1) + url
        // The account's token goes out with every request for the song, so each address must be Apple's.
        if (!from(whole, "apple.com")) throw IOException("asset_host")
        return whole
    }

    /** The init data Widevine wants for a key id: a `pssh` box around the key's header, as the desktop builds it. */
    private fun pssh(keyId: ByteArray): ByteArray {
        val header = ByteArrayOutputStream()
        header.write(0x08)
        header.write(0x01)
        header.write(0x12)
        var length = keyId.size
        while (length >= 0x80) {
            header.write((length and 0x7f) or 0x80)
            length = length shr 7
        }
        header.write(length)
        header.write(keyId, 0, keyId.size)
        header.write(0x1a)
        header.write(0x00)
        header.write(0x32)
        header.write(0x00)
        val payload = header.toByteArray()
        val system = byteArrayOf(
            0xed.toByte(), 0xef.toByte(), 0x8b.toByte(), 0xa9.toByte(), 0x79, 0xd6.toByte(), 0x4a, 0xce.toByte(),
            0xa3.toByte(), 0xc8.toByte(), 0x27, 0xdc.toByte(), 0xd5.toByte(), 0x1d, 0x21, 0xed.toByte()
        )
        val box = ByteBuffer.allocate(32 + payload.size)
        box.putInt(32 + payload.size).put(byteArrayOf('p'.code.toByte(), 's'.code.toByte(), 's'.code.toByte(), 'h'.code.toByte()))
            .putInt(0).put(system).putInt(payload.size).put(payload)
        return box.array()
    }

    /**
     * A protected song's playlist as Android's player reads one. Apple names the key in its own spelling and
     * the song's file relative to the playlist; the player wants the standard spelling with the init data, and
     * whole addresses. Keys for other DRM systems are left out.
     */
    private fun readable(into: Whole, text: String, base: String) {
        val out = StringBuilder()
        for (raw in text.pieces("\n")) {
            var line = raw.trimmed()
            if (line.startsWith("#EXT-X-KEY:")) {
                val key = attributes(line.substring(11))
                val uri = key["URI"]
                if (uri == null || uri.startsWith("skd://") || uri.indexOf(',') < 0 ||
                    !(WIDEVINE == key["KEYFORMAT"] || "ISO-23001-7" == key["METHOD"])
                ) {
                    continue
                }
                val box = pssh(Base64.decode(uri.substring(uri.lastIndexOf(',') + 1), Base64.DEFAULT))
                into.keyUri = uri
                out.append("#EXT-X-KEY:METHOD=SAMPLE-AES-CTR,KEYFORMAT=\"").append(WIDEVINE)
                    .append("\",KEYFORMATVERSIONS=\"1\",URI=\"data:text/plain;base64,")
                    .append(Base64.encodeToString(box, Base64.NO_WRAP)).append("\"\n")
                continue
            }
            if (line.startsWith("#EXT-X-MAP:")) {
                val map = attributes(line.substring(11))
                val uri = map["URI"] ?: throw IOException("no_map")
                val tag = StringBuilder("#EXT-X-MAP:URI=\"").append(absolute(uri, base)).append('"')
                if (map.containsKey("BYTERANGE")) tag.append(",BYTERANGE=\"").append(map["BYTERANGE"]).append('"')
                line = tag.toString()
            } else if (line.isNotEmpty() && !line.startsWith("#")) {
                line = absolute(line, base)
            }
            out.append(line).append('\n')
        }
        if (into.keyUri.isEmpty()) throw IOException("no_widevine_key")
        into.hls = out.toString()
    }

    /**
     * Asks Apple where a whole song is, as its web player asks. Throws when the account may not stream it, so the
     * caller can fall back to the preview. `small` asks for the 64 kbps encode before the 256 kbps one.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun appleWhole(context: Context, id: String, small: Boolean): Whole {
        val answer = applePlay(context, PLAYBACK, JSONObject().put(if (mine(id)) "universalLibraryId" else "salableAdamId", id))
        val failure = if (answer.isNull("failureType")) "" else answer.optString("failureType")
        if (failure.isNotEmpty()) throw IOException(if (failure.matches(Regex("[0-9A-Za-z_]{1,24}"))) "refused_$failure" else "refused")
        val songs = answer.optJSONArray("songList")
        val song = songs?.optJSONObject(0) ?: throw IOException("no_song")
        if (!song.isNull("hls-playlist-url") && song.optString("hls-playlist-url").isNotEmpty()) throw IOException("hls_only")
        val assets = song.optJSONArray("assets") ?: throw IOException("no_asset")
        val whole = Whole(appleTokens(context).second)
        whole.library = mine(id)
        val named = song.opt("songId")
        whole.song = if (named is Number || (named is String && named.isNotEmpty())) named.toString() else id
        // The two encodes the phone's Widevine can open. Apple's other flavours are under its own key system.
        for (flavor in if (small) arrayOf("32:ctrp64", "28:ctrp256") else arrayOf("28:ctrp256", "32:ctrp64")) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i)
                if (asset == null || flavor != asset.optString("flavor") || asset.optString("URL").isEmpty()) continue
                val url = absolute(asset.optString("URL"), "")
                val list = call(url, null, mapOf("User-Agent" to SAFARI))
                if (list.code >= 400) throw IOException("HTTP " + list.code)
                if (list.text.length > (1 shl 20)) throw IOException("playlist_too_long")
                readable(whole, list.text, url)
                return whole
            }
        }
        // A song the listener uploaded has no protection and no playlist: one file, played as it is.
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i)
            val flavor = if (asset == null || asset.isNull("flavor")) "" else asset.optString("flavor")
            val url = if (asset == null) "" else asset.optString("URL")
            if (url.isEmpty() || !(flavor.isEmpty() || flavor == "item:audio")) continue
            val query = url.indexOf('?')
            if ((if (query < 0) url else url.substring(0, query)).endsWith(".m3u8")) continue
            whole.plain = absolute(url, "")
            return whole
        }
        throw IOException("no_asset")
    }

    /** Carries the phone's license request to Apple and Apple's license back. Neither is kept or logged. */
    @JvmStatic
    @Throws(Exception::class)
    fun appleLicense(context: Context, challenge: ByteArray, whole: Whole): ByteArray {
        val answer = applePlay(
            context, LICENSE,
            JSONObject().put("challenge", Base64.encodeToString(challenge, Base64.NO_WRAP)).put("key-system", "com.widevine.alpha")
                .put("uri", whole.keyUri).put("adamId", whole.song).put("isLibrary", whole.library).put("user-initiated", true)
        )
        if (answer.optInt("errorCode") != 0) throw IOException("license_" + answer.optInt("errorCode"))
        val license = if (answer.isNull("license")) "" else answer.optString("license")
        if (license.isEmpty()) throw IOException("no_license")
        return Base64.decode(license, Base64.DEFAULT)
    }

    // ---- Apple Music, the rest of what the desktop reads ---------------------------------------------
    // The account's home page, stations, credits, links and the list of artists whose music is made by AI.
    // Every answer is read leniently: a row that is not what it should be is left out, never an error.

    /** One POST to the API, as the web player makes it. */
    private fun applePost(context: Context, path: String, body: JSONObject?): JSONObject {
        var attempt = 0
        while (true) {
            val (token, account) = appleTokens(context)
            val headers = HashMap<String, String>()
            headers["Authorization"] = "Bearer $token"
            headers["Music-User-Token"] = account
            headers["Origin"] = APPLE_PAGE
            headers["Referer"] = "$APPLE_PAGE/"
            headers["User-Agent"] = SAFARI
            headers["Accept"] = "application/json"
            headers["Content-Type"] = "application/json"
            val got = call(APPLE_API + path, body?.toString() ?: "", headers)
            if (got.code == 401 && attempt == 0) {
                synchronized(APPLE) { if (token == bearer) bearer = null }
                attempt++
                continue
            }
            if (got.code == 401 || got.code == 403) throw IOException("rejected")
            if (got.code == 404) throw IOException("missing")
            if ((got.code == 429 || got.code >= 500) && attempt < 3) {
                Thread.sleep(400L shl attempt)
                attempt++
                continue
            }
            if (got.code >= 400) throw IOException("HTTP " + got.code)
            return if (got.text.trimmed().isEmpty()) JSONObject() else JSONObject(got.text)
        }
    }

    private fun rows(holder: JSONObject?, relation: String): JSONArray? {
        val links = holder?.optJSONObject("relationships")
        val one = links?.optJSONObject(relation)
        return one?.optJSONArray("data")
    }

    /** A song from any listing. A library song with no cover or no artist of its own takes them from the catalog song behind it. */
    private fun appleRow(o: JSONObject?): Track? {
        val t = (if (o == null) null else appleSong(o)) ?: return null
        if (t.artwork.isNotEmpty() && t.artist.isNotEmpty()) return t
        val behind = rows(o, "catalog")
        val catalog = behind?.optJSONObject(0)
        val a = catalog?.optJSONObject("attributes")
        var artist = t.artist
        if (artist.isEmpty()) {
            val people = rows(o, "artists")
            val names = StringBuilder()
            if (people != null) {
                for (i in 0 until people.length()) {
                    val p = people.optJSONObject(i)
                    val pa = p?.optJSONObject("attributes")
                    val name = if (pa == null) "" else pa.optString("name")
                    if (name.isNotEmpty()) names.append(if (names.isNotEmpty()) ", " else "").append(name)
                }
            }
            artist = if (names.isNotEmpty()) names.toString() else if (a == null) "" else a.optString("artistName")
        }
        val better = Track(
            t.id, t.title, artist, if (t.album.isEmpty() && a != null) a.optString("albumName") else t.album, "applemusic",
            if (t.duration > 0 || a == null) t.duration else a.optLong("durationInMillis"),
            if (t.artwork.isEmpty() && a != null) appleCover(a) else t.artwork
        )
        better.added = t.added
        return better
    }

    /** A playlist or an album as a card of the home page; an album opens as the list of its songs. */
    private fun appleCard(o: JSONObject?): JSONObject? {
        val type = if (o == null) "" else o.optString("type")
        val id = if (o == null) "" else o.optString("id")
        val a = o?.optJSONObject("attributes")
        if (a == null || id.isEmpty() || a.optString("name").isEmpty()) return null
        val album = type == "albums" || type == "library-albums"
        if (!album && type != "playlists" && type != "library-playlists") return null
        val cover = appleCover(a)
        val owner = if (album) a.optString("artistName") else a.optString("curatorName")
        return JSONObject().put("kind", "playlist").put("id", if (album) "album:$id" else id).put("title", a.optString("name"))
            .put("source", "applemusic").put("owner", owner).put("artwork", if (cover.isEmpty()) "" else "server:applemusic:$cover")
    }

    private fun section(title: String, items: JSONArray): JSONObject = JSONObject().put("title", title).put("items", items)

    /** The phone's offset from UTC as Apple's Listen Now page wants it, `+08:00`; Apple refuses the page without one. */
    private fun offset(): String = OffsetDateTime.now().offset.id.replace("Z", "+00:00")

    /**
     * The account's home page as the desktop reads it: what was played lately, then the shelves Apple picks for
     * the listener on its Listen Now page, and the storefront's charts when Apple picks nothing.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun home(context: Context): JSONObject {
        val sections = JSONArray()
        val quick = JSONArray()
        var refused = 0
        try {
            val data = apple(context, "/me/recent/played/tracks?limit=30&types=songs&include%5Bsongs%5D=artists,albums").optJSONArray("data")
            val cards = JSONArray()
            val seen = HashSet<String>()
            if (data != null) {
                for (i in 0 until data.length()) {
                    val t = appleRow(data.optJSONObject(i))
                    if (t == null || !seen.add(t.id)) continue
                    cards.put(JSONObject().put("kind", "track").put("track", t.json()))
                    if (quick.length() < 12) quick.put(t.json())
                }
            }
            if (cards.length() > 0) sections.put(section(Languages.string(context, R.string.apple_home_recent), cards))
        } catch (e: IOException) {
            if ("rejected" == e.message) throw e
            refused++
        }
        try {
            val groups = apple(
                context,
                "/me/recommendations?name=listen-now&platform=web&timezone=" + enc(offset()) +
                    "&types=albums,library-albums,library-playlists,playlists,songs,stations&with=library&extend=trackCount"
            ).optJSONArray("data")
            if (groups != null) {
                for (g in 0 until groups.length()) {
                    val group = groups.optJSONObject(g)
                    val ga = group?.optJSONObject("attributes")
                    val name = ga?.optJSONObject("title")
                    val title = if (name == null) "" else name.optString("stringForDisplay")
                    val contents = rows(group, "contents")
                    val cards = JSONArray()
                    if (contents != null) {
                        for (i in 0 until contents.length()) {
                            if (cards.length() >= 30) break
                            val row = contents.optJSONObject(i)
                            var card = appleCard(row)
                            if (card == null) {
                                val t = appleRow(row)
                                if (t != null) card = JSONObject().put("kind", "track").put("track", t.json())
                            }
                            if (card != null) cards.put(card)
                        }
                    }
                    if (cards.length() > 0) {
                        sections.put(section(if (title.isEmpty()) Languages.string(context, R.string.apple_home_for_you) else title, cards))
                    }
                }
            }
        } catch (e: IOException) {
            if ("rejected" == e.message) throw e
            refused++
        }
        if (sections.length() < 2) {
            try {
                val results = apple(context, "/catalog/" + storefront(context) + "/charts?types=songs,playlists,albums&limit=30")
                    .optJSONObject("results")
                for (kind in arrayOf("songs", "playlists", "albums")) {
                    val charts = results?.optJSONArray(kind)
                    val chart = charts?.optJSONObject(0)
                    val data = chart?.optJSONArray("data")
                    val cards = JSONArray()
                    if (data != null) {
                        for (i in 0 until data.length()) {
                            val row = data.optJSONObject(i)
                            var card = appleCard(row)
                            if (card == null) {
                                val t = appleRow(row)
                                if (t != null) card = JSONObject().put("kind", "track").put("track", t.json())
                            }
                            if (card != null) cards.put(card)
                        }
                    }
                    // Cards come only out of a chart, so there is one to name the shelf whenever there are any.
                    if (chart != null && cards.length() > 0) {
                        sections.put(section(chart.optString("name", Languages.string(context, R.string.apple_home_charts)), cards))
                    }
                }
            } catch (e: IOException) {
                refused++
            }
        }
        if (sections.length() == 0 && refused > 0) throw IOException("home")
        return JSONObject().put("sections", sections).put("quick_picks", quick)
    }

    /** The station being listened to: the radio it was made for and Apple's name for it. */
    private var stationFor: String? = null
    private var stationId: String? = null

    /**
     * More songs like `seed`, as Apple's own station for it plays them. `radio` names the listening the songs
     * are for: the first ask of one makes the station, and each later ask takes the station's next stretch.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun station(context: Context, seed: String, radio: String): MutableList<Track> {
        val running = synchronized(APPLE) { if (radio == stationFor) stationId else null }
        val found = ArrayList<Track>()
        if (running != null) {
            appleGather2(
                applePost(context, "/me/stations/next-tracks/" + enc(running) + "?limit=10&include%5Bsongs%5D=artists,albums", null)
                    .optJSONArray("data"),
                found
            )
            return found
        }
        var id = seed
        if (mine(seed)) {
            // A station is made from a catalog song: a library song is asked which one it plays as.
            val own = appleFirst(apple(context, "/me/library/songs/" + enc(seed)))
            val a = own?.optJSONObject("attributes")
            val params = a?.optJSONObject("playParams")
            id = if (params == null) "" else params.optString("catalogId")
            if (id.isEmpty()) return found
        }
        val answer = applePost(
            context, "/me/stations/continuous?with=tracks&limit%5Bresults%3Atracks%5D=10&include%5Bsongs%5D=artists,albums",
            JSONObject().put("data", JSONArray().put(JSONObject().put("id", id).put("type", "songs")))
        )
        val results = answer.optJSONObject("results")
        val made = results?.optJSONObject("station")
        val name = if (made == null) "" else made.optString("id")
        if (name.isNotEmpty()) {
            synchronized(APPLE) {
                stationFor = radio
                stationId = name
            }
        }
        val tracks = results?.optJSONObject("tracks")
        appleGather2(if (tracks != null) tracks.optJSONArray("data") else results?.optJSONArray("tracks"), found)
        return found
    }

    private fun appleGather2(rows: JSONArray?, into: MutableList<Track>) {
        if (rows == null) return
        for (i in 0 until rows.length()) {
            val t = appleRow(rows.optJSONObject(i))
            if (t != null) into.add(t)
        }
    }

    /** The catalog song a song plays as, or "" for an upload that is in no catalog. */
    private fun catalogId(context: Context, id: String): String {
        if (!mine(id)) return id
        val own = appleFirst(apple(context, "/me/library/songs/" + enc(id)))
        val a = own?.optJSONObject("attributes")
        val params = a?.optJSONObject("playParams")
        return if (params == null) "" else params.optString("catalogId")
    }

    /**
     * A song's credits sheet, as the web player shows it: one row for each person and role, `section` saying
     * whether they performed, wrote or produced. Empty for an upload and for a song Apple lists nobody for.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun credits(context: Context, id: String): JSONArray {
        val out = JSONArray()
        val catalog = catalogId(context, id)
        if (catalog.isEmpty()) return out
        val categories = try {
            apple(context, "/catalog/" + storefront(context) + "/songs/" + enc(catalog) + "/credits").optJSONArray("data")
        } catch (e: IOException) {
            if ("missing" == e.message) return out
            throw e
        }
        if (categories != null) {
            for (c in 0 until categories.length()) {
                val category = categories.optJSONObject(c)
                val ca = category?.optJSONObject("attributes")
                val kind = if (ca == null) "" else ca.optString("kind")
                val section = when (kind) {
                    "performer" -> "performance"
                    "composer-and-lyrics" -> "writing"
                    "production-and-engineering" -> "production"
                    else -> "other"
                }
                val people = rows(category, "credit-artists") ?: continue
                for (p in 0 until people.length()) {
                    val person = people.optJSONObject(p)
                    val pa = person?.optJSONObject("attributes")
                    val name = if (pa == null) "" else pa.optString("name").trimmed()
                    if (pa == null || name.isEmpty()) continue
                    val roles = pa.optJSONArray("roleNames")
                    val held = StringBuilder()
                    if (roles != null) {
                        for (r in 0 until roles.length()) {
                            if (roles.optString(r).isNotEmpty()) held.append(if (held.isNotEmpty()) ", " else "").append(roles.optString(r))
                        }
                    }
                    out.put(JSONObject().put("section", section).put("name", name).put("role", held.toString()))
                }
            }
        }
        return out
    }

    // Soul Over AI's list of artists whose music is made by AI (github.com/xoundbyte/soul-over-ai), at the
    // revision the desktop reads. Apple marks nothing itself, so a song is matched by the artists it credits.
    private const val AI_LIST = "https://raw.githubusercontent.com/xoundbyte/soul-over-ai/c9e2e0f036a04d4f9f62b2614912b96bcdc8c017/dist/artists.json"
    private var aiArtists: Set<String>? = null

    private fun aiArtists(): Set<String> {
        synchronized(AI_LIST) { aiArtists?.let { return it } }
        val got = call(AI_LIST, null, mapOf("Accept" to "application/json"))
        if (got.code >= 400) throw IOException("HTTP " + got.code)
        val list = JSONArray(got.text)
        val ids = HashSet<String>()
        for (i in 0 until list.length()) {
            val artist = list.optJSONObject(i)
            if (artist == null || artist.optBoolean("removed")) continue
            // An entry that says AI only finished songs a person made is not counted, as on the desktop.
            val parts = artist.optJSONArray("disclosureTypes")
            var finishing = artist.optString("disclosure") == "partial" && parts != null && parts.length() > 0
            if (parts != null) {
                var p = 0
                while (finishing && p < parts.length()) {
                    val part = parts.optString(p)
                    finishing = part == "mastering" || part == "mixing" || part == "lyrics"
                    p++
                }
            }
            val id = artist.optString("apple")
            if (!finishing && id.isNotEmpty()) ids.add(id)
        }
        synchronized(AI_LIST) { aiArtists = ids }
        return ids
    }

    /** Whether a song is by an artist listed as making music with AI. Songs from before 2023, or with no date, are left alone. */
    @JvmStatic
    @Throws(Exception::class)
    fun madeByAi(context: Context, id: String): Boolean {
        val catalog = catalogId(context, id)
        if (catalog.isEmpty()) return false
        val song = appleFirst(apple(context, "/catalog/" + storefront(context) + "/songs/" + enc(catalog) + "?include=artists"))
        val a = song?.optJSONObject("attributes")
        val date = if (a == null) "" else a.optString("releaseDate")
        if (date.length < 4 || !date.substring(0, 4).matches(Regex("\\d{4}")) || date.substring(0, 4).toInt() < 2023) return false
        val artists = rows(song, "artists")
        val listed = aiArtists()
        if (artists != null) {
            for (i in 0 until artists.length()) {
                val artist = artists.optJSONObject(i)
                if (artist != null && listed.contains(artist.optString("id"))) return true
            }
        }
        return false
    }

    /**
     * What an Apple Music link points at, as {kind, id}: music.apple.com pages, with or without the name before
     * the id. A song shared from its album page is the album's address with the song in `?i=`. Null for any other text.
     */
    @JvmStatic
    fun link(text: String?): Array<String>? {
        if (text == null) return null
        try {
            val uri = URI.create(text.trimmed())
            val scheme = uri.scheme
            val host = uri.host
            if (scheme == null || host == null || scheme !in listOf("https", "http", "music", "itms", "itmss") ||
                host !in listOf("music.apple.com", "geo.music.apple.com", "itunes.apple.com")
            ) {
                return null
            }
            val parts = if (uri.path == null) emptyArray() else uri.path.pieces("/")
            for (i in 0 until parts.size - 1) {
                val kind = parts[i]
                if (kind !in listOf("album", "song", "artist", "playlist")) continue
                val id = parts[parts.size - 1]
                if (!id.matches(Regex("[A-Za-z0-9._-]{1,80}"))) return null
                if (kind == "album" && uri.query != null) {
                    for (pair in uri.query.pieces("&")) {
                        if (pair.startsWith("i=") && pair.substring(2).matches(Regex("\\d{1,20}"))) return arrayOf("song", pair.substring(2))
                    }
                }
                return arrayOf(kind, id)
            }
        } catch (notALink: Exception) {
        }
        return null
    }

    // ---- Albums and artists ------------------------------------------------------------------------
    /** The album a song is on and its first artist. An upload that is in no catalog has neither. */
    @JvmStatic
    @Throws(Exception::class)
    fun about(context: Context, track: Track): Catalog.Ref {
        val ref = Catalog.Ref()
        if (track.source == "deezer") {
            if (!track.id.matches(DIGITS)) throw IOException("missing")
            val o = try {
                deezerPublic("/track/" + track.id)
            } catch (unavailable: IOException) {
                null
            }
            val album = o?.optJSONObject("album")
            val artist = o?.optJSONObject("artist")
            if (album != null && album.optLong("id") > 0) {
                ref.album = "album:" + album.optLong("id")
                ref.albumTitle = plain(first(album, "title"))
                val cover = deezerCover(album)
                ref.albumArt = if (cover.isEmpty()) "" else "server:deezer:$cover"
            }
            if (artist != null && artist.optLong("id") > 0) {
                ref.artist = artist.optLong("id").toString()
                ref.artistName = plain(first(artist, "name"))
            }
            if (ref.album.isEmpty() && ref.artist.isEmpty()) {
                // The public api says nothing of a song where Deezer is not sold: the account's own gateway does.
                val own = gateway(context, "song.getData", JSONObject().put("sng_id", track.id))
                val albumId = first(own, "ALB_ID")
                val artistId = first(own, "ART_ID")
                if (albumId.matches(POSITIVE)) {
                    ref.album = "album:$albumId"
                    ref.albumTitle = plain(first(own, "ALB_TITLE"))
                    val cover = deezerCover(own)
                    ref.albumArt = if (cover.isEmpty()) "" else "server:deezer:$cover"
                }
                if (artistId.matches(POSITIVE)) {
                    ref.artist = artistId
                    ref.artistName = plain(first(own, "ART_NAME"))
                }
            }
            return ref
        }
        val id = catalogId(context, track.id)
        if (id.isEmpty()) throw IOException("missing")
        val song = appleFirst(apple(context, "/catalog/" + storefront(context) + "/songs/" + enc(id) + "?include=artists,albums"))
        val albums = rows(song, "albums")
        val artists = rows(song, "artists")
        val album = albums?.optJSONObject(0)
        val artist = artists?.optJSONObject(0)
        val aa = album?.optJSONObject("attributes")
        val pa = artist?.optJSONObject("attributes")
        if (album != null && album.optString("id").isNotEmpty()) {
            ref.album = "album:" + album.optString("id")
            ref.albumTitle = if (aa == null) "" else aa.optString("name")
            val cover = if (aa == null) "" else appleCover(aa)
            ref.albumArt = if (cover.isEmpty()) "" else "server:applemusic:$cover"
        }
        if (artist != null && artist.optString("id").isNotEmpty()) {
            ref.artist = artist.optString("id")
            ref.artistName = if (pa == null) "" else pa.optString("name")
        }
        return ref
    }

    /** An artist's page: the songs the service ranks first, and the albums. */
    @JvmStatic
    @Throws(Exception::class)
    fun artist(context: Context, kind: String, id: String, name: String): Catalog.Page {
        val page = Catalog.Page()
        page.name = name
        if (!id.matches(Regex("[0-9]+"))) throw IOException("artist_id")
        if (kind == "deezer") {
            try {
                val o = deezerPublic("/artist/$id")
                if (plain(first(o, "name")).isNotEmpty()) page.name = plain(first(o, "name"))
                val picture = first(o, "picture_big")
                page.artwork = if (from(picture, "dzcdn.net")) "server:deezer:$picture" else ""
            } catch (unavailable: IOException) {
            }
            try {
                deezerGather(deezerPublic("/artist/$id/top?limit=30").optJSONArray("data"), page.songs)
            } catch (unavailable: IOException) {
            }
            // The public api lists nothing where Deezer is not sold, so the account's own gateway is asked then.
            if (page.songs.isEmpty()) {
                deezerGather(gateway(context, "artist.getTopTrack", JSONObject().put("art_id", id).put("nb", 30)).optJSONArray("data"), page.songs)
            }
            var albums = try {
                deezerPublic("/artist/$id/albums?limit=50").optJSONArray("data")
            } catch (unavailable: IOException) {
                null
            }
            if (albums == null || albums.length() == 0) {
                albums = gateway(
                    context, "album.getDiscography",
                    JSONObject().put("art_id", id).put("discography_mode", "all").put("nb", 50).put("nb_songs", 0).put("start", 0)
                ).optJSONArray("data")
            }
            if (albums != null) {
                for (i in 0 until albums.length()) {
                    val a = albums.optJSONObject(i)
                    val album = if (a == null) "" else first(a, "id", "ALB_ID")
                    if (a == null || !album.matches(POSITIVE)) continue
                    val cover = deezerCover(a)
                    page.albums.put(
                        Catalog.card(
                            "deezer", "album:$album", plain(first(a, "title", "ALB_TITLE")),
                            Catalog.year(first(a, "release_date", "DIGITAL_RELEASE_DATE", "PHYSICAL_RELEASE_DATE")),
                            if (cover.isEmpty()) "" else "server:deezer:$cover"
                        )
                    )
                }
            }
            return page
        }
        val catalog = "/catalog/" + storefront(context) + "/artists/" + id
        val o = appleFirst(apple(context, catalog))
        val a = o?.optJSONObject("attributes")
        if (a != null) {
            if (a.optString("name").isNotEmpty()) page.name = a.optString("name")
            val cover = appleCover(a)
            page.artwork = if (cover.isEmpty()) "" else "server:applemusic:$cover"
        }
        appleGather2(apple(context, "$catalog/view/top-songs?limit=30").optJSONArray("data"), page.songs)
        val albums = apple(context, "$catalog/albums?limit=50").optJSONArray("data")
        if (albums != null) {
            for (i in 0 until albums.length()) {
                val row = albums.optJSONObject(i)
                val card = appleCard(row)
                if (row == null || card == null) continue
                val ra = row.optJSONObject("attributes")
                card.remove("kind")
                card.put("album", true).put("owner", if (ra == null) "" else Catalog.year(ra.optString("releaseDate")))
                page.albums.put(card)
            }
        }
        return page
    }

    /** The songs a link opens: the song itself, an album's or a playlist's songs, or an artist's best known ones. */
    @JvmStatic
    @Throws(Exception::class)
    fun linked(context: Context, link: Array<String>): MutableList<Track> {
        val kind = link[0]
        val id = link[1]
        val catalog = "/catalog/" + storefront(context)
        val found = ArrayList<Track>()
        when (kind) {
            "song" -> appleGather2(
                apple(
                    context,
                    if (mine(id)) "/me/library/songs/" + enc(id) + "?include=catalog"
                    else catalog + "/songs/" + enc(id) + "?include%5Bsongs%5D=artists,albums"
                ).optJSONArray("data"),
                found
            )
            "album" -> return appleList(context, "album:$id")
            "playlist" -> return appleList(context, id)
            else -> appleGather2(apple(context, catalog + "/artists/" + enc(id) + "/view/top-songs?limit=30").optJSONArray("data"), found)
        }
        return found
    }

    // A song's whereabouts are good for a while after Apple names them: a song played again, taken up where it
    // was left, or started anew after the connection broke, is not asked for twice.
    private const val WHOLE_FOR = 4 * 60 * 1000L
    private val wholes: MutableMap<String, Pair<Long, Whole>> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Pair<Long, Whole>>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, Whole>>?): Boolean = size > 8
        }
    )

    @JvmStatic
    @Throws(Exception::class)
    fun whole(context: Context, id: String, small: Boolean): Whole {
        val key = id + if (small) "|small" else ""
        val kept = wholes[key]
        if (kept != null && SystemClock.elapsedRealtime() - kept.first < WHOLE_FOR) return kept.second
        val asked = appleWhole(context, id, small)
        wholes[key] = Pair(SystemClock.elapsedRealtime(), asked)
        return asked
    }

    /** Forgets where a song was, when playing it from there failed. */
    @JvmStatic
    fun forgetWhole(id: String) {
        wholes.remove(id)
        wholes.remove("$id|small")
    }
}
