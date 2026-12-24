package org.sonora.personal

import android.content.Context
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.OffsetDateTime
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

/**
 * Tidal, and the desktop's self-hosted sources: a Jellyfin, a Plex or a Subsonic server (Navidrome and the like). Each
 * keeps one sign in, encrypted on the phone; a password is used once to get the server's token and is never
 * kept. Songs play straight from the server. Addresses, tokens and answers are never logged.
 */
object MediaServer {
    @JvmField
    val KINDS = arrayOf("applemusic", "tidal", "deezer", "jellyfin", "plex", "subsonic")
    private const val PAGE = 500
    private const val MOST = 30000
    private val SIGNED = HashMap<String, JSONObject?>()

    /** A status and the body that came with it, whatever the status is. */
    private class Answer(val code: Int, val body: String)

    /** What a call about a Tidal playlist said, and the ETag it named: empty when it named none. */
    private class Tagged(val body: String, val etag: String)

    /** Java's own trim, which takes off spaces and control characters only: Kotlin's takes off every Unicode space. */
    private fun String.trimmed(): String = trim { it <= ' ' }

    @JvmStatic
    fun `is`(source: String?): Boolean {
        for (kind in KINDS) if (kind == source) return true
        return false
    }

    @JvmStatic
    fun label(kind: String): Int = when (kind) {
        "applemusic" -> R.string.applemusic
        "deezer" -> R.string.deezer
        "tidal" -> R.string.tidal
        "jellyfin" -> R.string.jellyfin
        "plex" -> R.string.plex
        else -> R.string.subsonic
    }

    /** The sign in for a server, or null when there is none. */
    @JvmStatic
    @Synchronized
    fun config(context: Context, kind: String): JSONObject? {
        if (SIGNED.containsKey(kind)) return SIGNED[kind]
        var found: JSONObject? = null
        try {
            val text = SecureStore(context, "server_$kind").read()
            if (text != null) found = JSONObject(text)
        } catch (ignored: Exception) {
        }
        SIGNED[kind] = found
        return found
    }

    // Deezer and Apple Music sign in on their own websites; WebAccount keeps that, and WebMusic reads them.
    @JvmStatic
    fun ready(context: Context, kind: String): Boolean =
        if (WebAccount.`is`(kind)) WebAccount.signedIn(context, kind) else config(context, kind) != null

    @JvmStatic
    fun name(context: Context, kind: String): String {
        if (WebAccount.`is`(kind)) return ""
        val c = config(context, kind)
        if (kind == "tidal") return c?.optString("user") ?: ""
        if (c == null) return ""
        val user = c.optString("user")
        return user + (if (user.isEmpty()) "" else " · ") + URI.create(c.optString("url")).host
    }

    @JvmStatic
    @Synchronized
    fun forget(context: Context, kind: String) {
        if (WebAccount.`is`(kind)) {
            WebAccount.forget(context, kind)
            return
        }
        SecureStore(context, "server_$kind").clear()
        SIGNED[kind] = null
    }

    // Static, as the other synchronized ones are, so that all of them wait on the one lock: the class.
    @JvmStatic
    @Synchronized
    private fun keep(context: Context, kind: String, config: JSONObject) {
        SecureStore(context, "server_$kind").save(config.toString())
        SIGNED[kind] = config
    }

    private fun need(context: Context, kind: String): JSONObject =
        config(context, kind) ?: throw IOException("signed_out")

    private fun enc(text: String): String = URLEncoder.encode(text, "UTF-8")

    /** The address as typed, made whole: a home server is most often plain http on the local network. */
    private fun address(typed: String): String {
        var url = typed.trimmed()
        while (url.endsWith("/")) url = url.substring(0, url.length - 1)
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "http://$url"
        val uri = URI.create(url)
        if (uri.host == null) throw IllegalArgumentException("address")
        return url
    }

    private fun request(url: String, body: String?, type: String?, headers: Map<String, String>): String {
        val uri = URI.create(url)
        val scheme = uri.scheme
        if ("https" != scheme && "http" != scheme) throw IllegalArgumentException("address")
        val connection = uri.toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 12000
        connection.readTimeout = 30000
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("User-Agent", "Sonora/0.4.1 (Android)")
        for ((header, value) in headers) connection.setRequestProperty(header, value)
        try {
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", type)
                val bytes = body.toByteArray(StandardCharsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { out -> out.write(bytes) }
            }
            val code = connection.responseCode
            if (code == 401 || code == 403) throw IOException("rejected")
            if (code >= 400) throw IOException("HTTP $code")
            return connection.inputStream.use { stream ->
                ByteArrayOutputStream().use { bytes ->
                    val buffer = ByteArray(16384)
                    var n: Int
                    while (stream.read(buffer).also { n = it } != -1) {
                        if (bytes.size() + n > 48 * 1024 * 1024) throw IOException("response too large")
                        bytes.write(buffer, 0, n)
                    }
                    bytes.toString("UTF-8")
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun md5(text: String): String {
        val out = StringBuilder()
        for (b in MessageDigest.getInstance("MD5").digest(text.toByteArray(StandardCharsets.UTF_8))) {
            out.append(String.format("%02x", b))
        }
        return out.toString()
    }

    private fun random(): String = UUID.randomUUID().toString().replace("-", "")

    // ---- Sign in -----------------------------------------------------------------------------------
    /**
     * Signs in and keeps the server's token. For Plex, a name signs in at plex.tv; with no name, the password
     * field holds the server's own token.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun connect(context: Context, kind: String, typed: String, user: String, password: String) {
        val url = address(typed)
        val config = JSONObject().put("url", url).put("user", user.trimmed())
        if (kind == "jellyfin") {
            val device = random()
            val answer = JSONObject(
                request(
                    "$url/Users/AuthenticateByName",
                    JSONObject().put("Username", user.trimmed()).put("Pw", password).toString(),
                    "application/json",
                    mapOf("Authorization" to jellyfinMark(device, null)),
                ),
            )
            val token = answer.optString("AccessToken")
            val id = answer.optJSONObject("User")?.optString("Id") ?: ""
            if (token.isEmpty() || id.isEmpty()) throw IOException("rejected")
            config.put("token", token).put("user_id", id).put("device", device)
        } else if (kind == "subsonic") {
            val salt = random().substring(0, 12)
            config.put("salt", salt).put("token", md5(password + salt))
            subsonic(config, "ping", "")
        } else {
            val client = random()
            var token = password.trimmed()
            if (user.trimmed().isNotEmpty()) {
                val answer = JSONObject(
                    request(
                        "https://plex.tv/api/v2/users/signin",
                        "login=" + enc(user.trimmed()) + "&password=" + enc(password),
                        "application/x-www-form-urlencoded",
                        mapOf("X-Plex-Client-Identifier" to client, "X-Plex-Product" to "Sonora"),
                    ),
                )
                token = answer.optString("authToken")
            }
            if (token.isEmpty()) throw IOException("rejected")
            config.put("token", token).put("client", client)
            plex(config, "/library/sections", "")
        }
        keep(context, kind, config)
    }

    private fun jellyfinMark(device: String, token: String?): String =
        "MediaBrowser Client=\"Sonora\", Device=\"Android\", DeviceId=\"$device\", Version=\"0.4.1\"" +
            (if (token == null) "" else ", Token=\"$token\"")

    private fun jellyfin(c: JSONObject, path: String): JSONObject = JSONObject(
        request(
            c.getString("url") + path,
            null,
            null,
            mapOf("Authorization" to jellyfinMark(c.optString("device"), c.getString("token"))),
        ),
    )

    private fun subsonicAuth(c: JSONObject): String =
        "u=" + enc(c.optString("user")) + "&t=" + c.getString("token") + "&s=" + c.getString("salt") + "&v=1.16.1&c=Sonora&f=json"

    private fun subsonic(c: JSONObject, call: String, more: String): JSONObject {
        val answer = JSONObject(request(c.getString("url") + "/rest/" + call + ".view?" + subsonicAuth(c) + more, null, null, emptyMap()))
            .optJSONObject("subsonic-response")
            ?: throw IOException("not_subsonic")
        if ("ok" != answer.optString("status")) {
            val error = answer.optJSONObject("error")
            val code = error?.optInt("code") ?: 0
            throw IOException(if (code == 40 || code == 41) "rejected" else "subsonic $code")
        }
        return answer
    }

    private fun plex(c: JSONObject, path: String, more: String): JSONObject =
        JSONObject(
            request(
                c.getString("url") + path + (if (path.contains("?")) "&" else "?") + "X-Plex-Token=" + enc(c.getString("token")) + more,
                null,
                null,
                mapOf("X-Plex-Client-Identifier" to c.optString("client"), "X-Plex-Product" to "Sonora"),
            ),
        ).optJSONObject("MediaContainer")
            ?: throw IOException("not_plex")

    // ---- Jellyfin remote control -------------------------------------------------------------------
    /** The other players signed in to the Jellyfin server that take commands: each with its id, a name, and what it plays. */
    @JvmStatic
    @Throws(Exception::class)
    fun players(context: Context): JSONArray {
        val c = config(context, "jellyfin") ?: throw IOException("rejected")
        val all = JSONArray(
            send("GET", c.getString("url") + "/Sessions?ControllableByUserId=" + enc(c.getString("user_id")), null, jellyfinHeaders(c)),
        )
        val out = JSONArray()
        for (i in 0 until all.length()) {
            val s = all.optJSONObject(i)
            if (s == null || !s.optBoolean("SupportsRemoteControl") || s.optString("DeviceId") == c.optString("device")) continue
            val item = s.optJSONObject("NowPlayingItem")
            val state = s.optJSONObject("PlayState")
            val artists = item?.optJSONArray("Artists")
            out.put(
                JSONObject().put("id", s.optString("Id")).put("name", s.optString("DeviceName")).put("client", s.optString("Client"))
                    .put("title", if (item == null) "" else item.optString("Name"))
                    .put("artist", if (artists == null || artists.length() == 0) "" else artists.optString(0))
                    .put("paused", state != null && state.optBoolean("IsPaused"))
                    .put("volume", if (state == null) -1 else state.optInt("VolumeLevel", -1)),
            )
        }
        return out
    }

    /**
     * Steers another player: "Playing/PlayPause", "Playing/NextTrack", "Playing/PreviousTrack", "Playing/Stop",
     * "Command/VolumeUp" or "Command/VolumeDown".
     */
    @JvmStatic
    @Throws(Exception::class)
    fun remote(context: Context, player: String, command: String) {
        val c = config(context, "jellyfin") ?: throw IOException("rejected")
        send("POST", c.getString("url") + "/Sessions/" + enc(player) + "/" + command, null, jellyfinHeaders(c))
    }

    /** Has another player play these songs of the server, the first one now. */
    @JvmStatic
    @Throws(Exception::class)
    fun remotePlay(context: Context, player: String, tracks: List<Track>) {
        val c = config(context, "jellyfin") ?: throw IOException("rejected")
        val ids = StringBuilder()
        for (t in tracks) {
            if (t.source == "jellyfin") {
                if (ids.isNotEmpty()) ids.append(',')
                ids.append(enc(t.id))
            }
        }
        if (ids.isEmpty()) throw IOException("nothing")
        send(
            "POST",
            c.getString("url") + "/Sessions/" + enc(player) + "/Playing?playCommand=PlayNow&itemIds=" + ids,
            null,
            jellyfinHeaders(c),
        )
    }

    // ---- Tidal -------------------------------------------------------------------------------------
    // Signs in the way the desktop does: the device flow a TV app uses, then the session is renewed as Tidal's
    // own app, which is served FLAC. Only streams Tidal sends in the clear are played; a protected one is refused.
    private const val TIDAL_DEVICE = "https://auth.tidal.com/v1/oauth2/device_authorization"
    private const val TIDAL_TOKEN = "https://auth.tidal.com/v1/oauth2/token"
    private const val TIDAL_API = "https://api.tidal.com/v1"
    private val TIDAL_DEVICE_CLIENT = arrayOf("fX2JxdmntZWK0ixT", "1Nn9AfDAjxrgJFJbKNWLeAyKGVGmINuXPPLHVXAvxAg=")
    private val TIDAL_APP_CLIENT = arrayOf("6BDSRdpK9hqEBTgU", "xeuPmY7nbpZ9IIbLAcQ93shka1VNheUAqN6IcszjTG8=")
    private const val TIDAL_SCOPE = "r_usr w_usr w_sub"
    private const val TIDAL_VERSION = "2025.7.16"
    private val TIDAL_REFUSALS = listOf("invalid_grant", "invalid_client", "unauthorized_client")
    private val TIDAL_RENEWING = Any()

    /** One call that answers with its status and body whatever the status is. */
    private fun exchange(url: String, form: String?, headers: Map<String, String>): Answer {
        val connection = URI.create(url).toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 12000
        connection.readTimeout = 30000
        connection.setRequestProperty("Accept", "application/json")
        for ((header, value) in headers) connection.setRequestProperty(header, value)
        try {
            if (form != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                val bytes = form.toByteArray(StandardCharsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { out -> out.write(bytes) }
            }
            val code = connection.responseCode
            val bytes = ByteArrayOutputStream()
            (if (code >= 400) connection.errorStream else connection.inputStream).use { stream ->
                val buffer = ByteArray(16384)
                var n = 0
                while (stream != null && stream.read(buffer).also { n = it } != -1) {
                    if (bytes.size() + n > 48 * 1024 * 1024) throw IOException("response too large")
                    bytes.write(buffer, 0, n)
                }
            }
            return Answer(code, bytes.toString("UTF-8"))
        } finally {
            connection.disconnect()
        }
    }

    private fun json(answer: Answer): JSONObject = try {
        JSONObject(answer.body)
    } catch (e: Exception) {
        JSONObject()
    }

    /** Asks Tidal for a code to approve this phone with: the code, where to approve it, and how to wait. */
    @JvmStatic
    @Throws(Exception::class)
    fun tidalBegin(): JSONObject {
        val answer = exchange(TIDAL_DEVICE, "client_id=" + TIDAL_DEVICE_CLIENT[0] + "&scope=" + enc(TIDAL_SCOPE), emptyMap())
        val device = json(answer)
        if (answer.code >= 400 || device.optString("deviceCode").isEmpty() || device.optString("userCode").isEmpty()) {
            throw IOException("HTTP ${answer.code}")
        }
        return device
    }

    /** Where the code is approved, with the code already filled in. */
    @JvmStatic
    fun tidalLink(device: JSONObject): String {
        var link = device.optString("verificationUriComplete")
        if (link.isEmpty()) link = "link.tidal.com/" + device.optString("userCode")
        return if (link.startsWith("http")) link else "https://$link"
    }

    /** Waits until the code is approved, then keeps the session. Throws "cancelled", "expired" or "rejected". */
    @JvmStatic
    @Throws(Exception::class)
    fun tidalFinish(context: Context, device: JSONObject, cancelled: AtomicBoolean) {
        var wait = maxOf(1L, device.optLong("interval", 5L)) * 1000
        val deadline = System.currentTimeMillis() + device.optLong("expiresIn", 300L) * 1000
        val form = "client_id=" + TIDAL_DEVICE_CLIENT[0] + "&client_secret=" + enc(TIDAL_DEVICE_CLIENT[1]) +
            "&device_code=" + enc(device.getString("deviceCode")) +
            "&grant_type=" + enc("urn:ietf:params:oauth:grant-type:device_code") + "&scope=" + enc(TIDAL_SCOPE)
        while (true) {
            var slept = 0L
            while (slept < wait) {
                if (cancelled.get()) throw IOException("cancelled")
                Thread.sleep(250)
                slept += 250
            }
            if (System.currentTimeMillis() >= deadline) throw IOException("expired")
            val answer = try {
                exchange(TIDAL_TOKEN, form, emptyMap())
            } catch (offline: IOException) {
                continue
            }
            val token = json(answer)
            if (answer.code < 400) {
                var signed = tidalSession(token, null)
                // Renewed as Tidal's own app the session is served FLAC; when that is not allowed it stays as it is.
                try {
                    val better = tidalRenew(signed, TIDAL_APP_CLIENT)
                    better.put("lane", "app")
                    signed = better
                } catch (refused: Exception) {
                    signed.put("lane", if ("rejected" == refused.message) "refused" else "device")
                }
                keep(context, "tidal", signed)
                try {
                    val user = tidal(context, "/users/" + signed.getString("user_id"), "")
                    var shown = user.optString("username")
                    if (shown.isEmpty() || shown == "null") {
                        shown = (user.optString("firstName") + " " + user.optString("lastName")).replace("null", "").trimmed()
                    }
                    // The session was kept just above; were it gone all the same, that fails into the catch below.
                    keep(context, "tidal", JSONObject(config(context, "tidal")!!.toString()).put("user", shown))
                } catch (unnamed: Exception) {
                }
                return
            }
            when (token.optString("error")) {
                "authorization_pending" -> {}
                "", "slow_down" -> wait += 5000
                "expired_token" -> throw IOException("expired")
                "access_denied" -> throw IOException("rejected")
                else -> throw IOException("HTTP ${answer.code}")
            }
        }
    }

    /** A session as it is kept, from a token answer; a renewal leaves out what does not change. */
    private fun tidalSession(token: JSONObject, before: JSONObject?): JSONObject {
        val user = token.optJSONObject("user")
        val id = when {
            user != null && user.has("userId") -> user.optLong("userId").toString()
            token.has("user_id") -> token.optLong("user_id").toString()
            before == null -> ""
            else -> before.optString("user_id")
        }
        var refresh = token.optString("refresh_token")
        if (refresh.isEmpty() && before != null) refresh = before.optString("refresh")
        val country = when {
            before != null -> before.optString("country")
            user != null && user.optString("countryCode").isNotEmpty() -> user.optString("countryCode")
            else -> "US"
        }
        if (id.isEmpty() || refresh.isEmpty() || token.optString("access_token").isEmpty()) throw IOException("rejected")
        return JSONObject().put("access", token.getString("access_token")).put("refresh", refresh)
            .put("expires", System.currentTimeMillis() + token.optLong("expires_in", 3600L) * 1000)
            .put("user_id", id).put("country", country)
            .put("lane", if (before == null) "device" else before.optString("lane", "device"))
            .put("user", if (before == null) "" else before.optString("user"))
    }

    private fun tidalRenew(stale: JSONObject, client: Array<String>): JSONObject {
        val answer = exchange(
            TIDAL_TOKEN,
            "client_id=" + client[0] + "&client_secret=" + enc(client[1]) + "&refresh_token=" + enc(stale.getString("refresh")) +
                "&grant_type=refresh_token&scope=" + enc(TIDAL_SCOPE),
            emptyMap(),
        )
        val token = json(answer)
        if (answer.code >= 400) {
            throw IOException(if (TIDAL_REFUSALS.contains(token.optString("error"))) "rejected" else "HTTP ${answer.code}")
        }
        return tidalSession(token, stale)
    }

    /** The access token, renewed when it is about to run out or was just refused. */
    private fun tidalToken(context: Context, refusedToken: String?): String {
        synchronized(TIDAL_RENEWING) {
            val c = need(context, "tidal")
            val stale = System.currentTimeMillis() + 300000 >= c.optLong("expires") || c.optString("access") == refusedToken
            if (!stale) return c.getString("access")
            val renewed = if (c.optString("lane") == "refused") {
                tidalRenew(c, TIDAL_DEVICE_CLIENT)
            } else {
                try {
                    tidalRenew(c, TIDAL_APP_CLIENT).apply { put("lane", "app") }
                } catch (refused: IOException) {
                    if ("rejected" != refused.message && c.optString("lane") != "device") throw refused
                    tidalRenew(c, TIDAL_DEVICE_CLIENT).apply { put("lane", if ("rejected" == refused.message) "refused" else "device") }
                }
            }
            keep(context, "tidal", renewed)
            return renewed.getString("access")
        }
    }

    private fun tidal(context: Context, path: String, query: String): JSONObject {
        var refusedToken: String? = null
        while (true) {
            val token = tidalToken(context, refusedToken)
            val answer = exchange(
                TIDAL_API + path + "?countryCode=" + enc(need(context, "tidal").optString("country", "US")) + query,
                null,
                mapOf("Authorization" to "Bearer $token", "x-tidal-client-version" to TIDAL_VERSION),
            )
            val code = answer.code
            val body = json(answer)
            if (code < 400) return body
            val sub = body.optInt("subStatus")
            // A 401 about the token renews it once; one about a single song is that song's own answer.
            if (code == 401 && refusedToken == null && (sub == 0 || sub == 6004 || sub == 11001 || sub == 11002 || sub == 11003)) {
                refusedToken = token
                continue
            }
            throw IOException(if (code == 401) "rejected" else "HTTP $code")
        }
    }

    /** Stars a song on Tidal, or takes the star away, as the desktop does: a form names the song to add, the address the one to remove. */
    private fun tidalFavorite(context: Context, id: String, on: Boolean) {
        var refusedToken: String? = null
        while (true) {
            val c = need(context, "tidal")
            val token = tidalToken(context, refusedToken)
            val at = TIDAL_API + "/users/" + enc(c.getString("user_id")) + "/favorites/tracks" + (if (on) "" else "/" + enc(id)) +
                "?countryCode=" + enc(c.optString("country", "US"))
            val headers = mapOf("Authorization" to "Bearer $token", "x-tidal-client-version" to TIDAL_VERSION)
            val code = if (on) {
                exchange(at, "trackIds=" + enc(id), headers).code
            } else {
                try {
                    send("DELETE", at, null, headers)
                    204
                } catch (refused: IOException) {
                    if ("rejected" != refused.message) throw refused
                    401
                }
            }
            if (code < 400) return
            // A refusal renews the token once, as a read does.
            if (code == 401 && refusedToken == null) {
                refusedToken = token
                continue
            }
            throw IOException(if (code == 401 || code == 403) "rejected" else "HTTP $code")
        }
    }

    private fun tidalImage(uuid: String, size: String): String =
        "https://resources.tidal.com/images/" + uuid.replace('-', '/') + "/" + size + ".jpg"

    private fun tidalSong(wrapper: JSONObject): Track? {
        val o = wrapper.optJSONObject("item") ?: wrapper
        if (wrapper.optString("type") == "video" || o.optString("type") == "Music Video" || !o.has("id")) return null
        var title = o.optString("title")
        val version = if (o.isNull("version")) "" else o.optString("version")
        if (version.isNotEmpty() && !title.contains(version)) title = "$title ($version)"
        val artist = StringBuilder()
        val names = o.optJSONArray("artists")
        if (names != null) {
            for (i in 0 until names.length()) {
                val one = names.optJSONObject(i)
                if (one == null || one.optString("name").isEmpty()) continue
                if (artist.isNotEmpty()) artist.append(", ")
                artist.append(one.optString("name"))
            }
        }
        if (artist.isEmpty()) o.optJSONObject("artist")?.let { artist.append(it.optString("name")) }
        val album = o.optJSONObject("album")
        val cover = if (album == null || album.isNull("cover")) "" else album.optString("cover")
        val t = Track(
            o.optLong("id").toString(),
            title,
            artist.toString(),
            if (album == null) "" else album.optString("title"),
            "tidal",
            o.optLong("duration") * 1000,
            if (cover.isEmpty()) "" else tidalImage(cover, "640x640"),
        )
        t.added = date(wrapper.optString("created"))
        return if (title.isEmpty()) null else t
    }

    /** Whether the listener asked for the best a service has. Only Tidal has more than lossless; elsewhere it is lossless. */
    @JvmStatic
    fun hiRes(context: Context): Boolean =
        "hires" == context.getSharedPreferences("view", 0).getString("stream_quality", "lossless")

    /**
     * A Tidal song at its best, when that was asked for: the DASH manifest Tidal answers with, which names FLAC
     * segments of up to 24 bits at 192 kHz. Null when the listener did not ask, when Tidal answers with one file
     * instead, and when the stream is protected or a spatial mix, so the caller goes on to [stream].
     */
    @JvmStatic
    fun tidalDash(context: Context, track: Track): String? {
        if (!hiRes(context)) return null
        try {
            val answer = tidal(
                context,
                "/tracks/" + enc(track.id) + "/playbackinfopostpaywall",
                "&audioquality=HI_RES_LOSSLESS&playbackmode=STREAM&assetpresentation=FULL",
            )
            if (answer.optString("assetPresentation") == "PREVIEW" || answer.optString("manifestMimeType") != "application/dash+xml") return null
            val manifest = String(Base64.decode(answer.optString("manifest"), Base64.DEFAULT), StandardCharsets.UTF_8)
            if (manifest.length > (1 shl 20) || manifest.contains("ContentProtection")) return null
            val codecs = Pattern.compile("codecs=\"([^\"]*)\"").matcher(manifest)
            while (codecs.find()) {
                val codec = codecs.group(1)!!.lowercase(Locale.ROOT)
                if (codec.startsWith("ec-3") || codec.startsWith("eac3") || codec.startsWith("ac-") || codec.startsWith("ac3") ||
                    codec.startsWith("ac4") || codec.startsWith("mh")
                ) {
                    return null
                }
            }
            Log.i(
                "Sonora",
                "tidal answers " + answer.optString("audioQuality").replace(Regex("[^A-Z_]"), "") + " at " +
                    answer.optInt("bitDepth") + "-bit " + answer.optInt("sampleRate") + " Hz",
            )
            return manifest
        } catch (e: Exception) {
            Log.w("Sonora", "tidal hi-res unavailable: " + e.javaClass.simpleName)
            return null
        }
    }

    /** Where a Tidal song plays from: one FLAC or AAC file. A protected, spatial or preview-only stream is refused. */
    private fun tidalStream(context: Context, track: Track): String {
        val asked = YouTubeAudio.quality(context)
        val qualities = when (asked) {
            "low" -> arrayOf("LOW", "HIGH")
            "lossless" -> arrayOf("LOSSLESS", "HIGH", "LOW")
            else -> arrayOf("HIGH", "LOW")
        }
        for (quality in qualities) {
            val answer = tidal(
                context,
                "/tracks/" + enc(track.id) + "/playbackinfopostpaywall",
                "&audioquality=$quality&playbackmode=STREAM&assetpresentation=FULL",
            )
            if (answer.optString("assetPresentation") == "PREVIEW") throw IOException("preview")
            if (answer.optString("manifestMimeType") != "application/vnd.tidal.bts") continue
            val manifest = JSONObject(String(Base64.decode(answer.optString("manifest"), Base64.DEFAULT), StandardCharsets.UTF_8))
            val protection = manifest.optString("encryptionType")
            val codec = manifest.optString("codecs").lowercase(Locale.ROOT)
            if (protection.isNotEmpty() && protection != "NONE") continue
            if (codec.startsWith("ec-3") || codec.startsWith("eac3") || codec.startsWith("ac-") || codec.startsWith("ac3") ||
                codec.startsWith("ac4") || codec.startsWith("mh")
            ) {
                continue
            }
            val urls = manifest.optJSONArray("urls")
            if (urls != null && urls.length() > 0 && urls.optString(0).startsWith("https://")) return urls.optString(0)
        }
        throw IOException("no_stream")
    }

    // ---- Library -----------------------------------------------------------------------------------
    private fun date(text: String): Long = try {
        OffsetDateTime.parse(
            if (text.length > 19 && !text.endsWith("Z") && !text.matches(Regex(".*[+-]\\d\\d:\\d\\d\$"))) text + "Z" else text,
        ).toInstant().toEpochMilli()
    } catch (e: Exception) {
        0L
    }

    private fun jellyfinSong(o: JSONObject): Track? {
        if (o.optString("Type", "Audio") != "Audio") return null
        val names = o.optJSONArray("Artists")
        val artist = StringBuilder()
        if (names != null) {
            for (i in 0 until names.length()) {
                if (i > 0) artist.append(", ")
                artist.append(names.optString(i))
            }
        }
        if (artist.isEmpty()) artist.append(o.optString("AlbumArtist"))
        val cover = when {
            o.optString("AlbumId").isNotEmpty() && o.optString("AlbumPrimaryImageTag").isNotEmpty() -> o.optString("AlbumId")
            o.optJSONObject("ImageTags")?.has("Primary") == true -> o.optString("Id")
            else -> ""
        }
        val t = Track(o.optString("Id"), o.optString("Name"), artist.toString(), o.optString("Album"), "jellyfin", o.optLong("RunTimeTicks") / 10000, cover)
        t.added = date(o.optString("DateCreated"))
        return if (t.id.isEmpty()) null else t
    }

    private fun subsonicSong(o: JSONObject): Track? {
        val t = Track(
            o.optString("id"),
            o.optString("title"),
            o.optString("artist"),
            o.optString("album"),
            "subsonic",
            o.optLong("duration") * 1000,
            o.optString("coverArt"),
        )
        t.added = date(o.optString("created"))
        return if (t.id.isEmpty() || o.optBoolean("isDir")) null else t
    }

    private fun plexSong(o: JSONObject): Track? {
        if (o.optString("type", "track") != "track") return null
        val media = o.optJSONArray("Media")
        val parts = if (media == null || media.length() == 0) null else media.optJSONObject(0).optJSONArray("Part")
        val part = if (parts == null || parts.length() == 0) "" else parts.optJSONObject(0).optString("key")
        if (part.isEmpty() || o.optString("ratingKey").isEmpty()) return null
        var artist = o.optString("originalTitle")
        if (artist.isEmpty()) artist = o.optString("grandparentTitle")
        var cover = o.optString("thumb")
        if (cover.isEmpty()) cover = o.optString("parentThumb")
        if (cover.isEmpty()) cover = o.optString("grandparentThumb")
        // The id carries the file's own path on the server, so playing a song asks the server nothing first.
        val t = Track(o.optString("ratingKey") + "|" + part, o.optString("title"), artist, o.optString("parentTitle"), "plex", o.optLong("duration"), cover)
        t.added = o.optLong("addedAt") * 1000
        return t
    }

    private fun gather(items: JSONArray?, kind: String, into: MutableMap<String, Track>) {
        if (items == null) return
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val t = when (kind) {
                "tidal" -> tidalSong(o)
                "jellyfin" -> jellyfinSong(o)
                "plex" -> plexSong(o)
                else -> subsonicSong(o)
            }
            if (t != null) into.putIfAbsent(t.id, t)
        }
    }

    /** Every song on the server, a page at a time. */
    @JvmStatic
    @Throws(Exception::class)
    fun songs(context: Context, kind: String): MutableList<Track> {
        if (WebAccount.`is`(kind)) return WebMusic.songs(context, kind)
        val c = need(context, kind)
        val found = LinkedHashMap<String, Track>()
        if (kind == "tidal") {
            for (start in 0 until MOST step 1000) {
                val items = tidal(
                    context,
                    "/users/" + c.getString("user_id") + "/favorites/tracks",
                    "&limit=1000&offset=$start&order=DATE&orderDirection=DESC",
                ).optJSONArray("items")
                gather(items, kind, found)
                if (items == null || items.length() < 1000) break
            }
            return ArrayList(found.values)
        }
        // Only the libraries the listener chose are read; with none chosen, every one is.
        val only = chosen(context, kind)
        val parts = if (only.isEmpty()) listOf("") else only
        if (kind == "jellyfin") {
            for (part in parts) {
                for (start in 0 until MOST step PAGE) {
                    val items = jellyfin(
                        c,
                        "/Users/" + c.getString("user_id") +
                            "/Items?IncludeItemTypes=Audio&Recursive=true&SortBy=SortName&Fields=DateCreated&EnableUserData=false&StartIndex=" +
                            start + "&Limit=" + PAGE + (if (part.isEmpty()) "" else "&ParentId=" + enc(part)),
                    ).optJSONArray("Items")
                    gather(items, kind, found)
                    if (items == null || items.length() < PAGE) break
                }
            }
        } else if (kind == "subsonic") {
            for (part in parts) {
                for (start in 0 until MOST step PAGE) {
                    val result = subsonic(
                        c,
                        "search3",
                        "&query=%22%22&artistCount=0&albumCount=0&songCount=" + PAGE + "&songOffset=" + start +
                            (if (part.isEmpty()) "" else "&musicFolderId=" + enc(part)),
                    ).optJSONObject("searchResult3")
                    val items = result?.optJSONArray("song")
                    gather(items, kind, found)
                    if (items == null || items.length() < PAGE) break
                }
            }
        } else {
            val sections = plex(c, "/library/sections", "").optJSONArray("Directory")
            if (sections != null) {
                for (s in 0 until sections.length()) {
                    val section = sections.optJSONObject(s)
                    if (section == null || section.optString("type") != "artist") continue
                    if (only.isNotEmpty() && !only.contains(section.optString("key"))) continue
                    for (start in 0 until MOST step PAGE) {
                        val items = plex(
                            c,
                            "/library/sections/" + section.optString("key") + "/all?type=10",
                            "&X-Plex-Container-Start=$start&X-Plex-Container-Size=$PAGE",
                        ).optJSONArray("Metadata")
                        gather(items, kind, found)
                        if (items == null || items.length() < PAGE) break
                    }
                }
            }
        }
        return ArrayList(found.values)
    }

    /** The server's playlists, in the shape the other services' playlists are kept in. */
    @JvmStatic
    @Throws(Exception::class)
    fun playlists(context: Context, kind: String): JSONArray {
        if (WebAccount.`is`(kind)) return WebMusic.playlists(context, kind)
        val c = need(context, kind)
        val out = JSONArray()
        if (kind == "tidal") {
            for (start in 0 until 5000 step 50) {
                val items = tidal(
                    context,
                    "/users/" + c.getString("user_id") + "/playlistsAndFavoritePlaylists",
                    "&limit=50&offset=$start&order=DATE&orderDirection=DESC",
                ).optJSONArray("items")
                if (items != null) {
                    for (i in 0 until items.length()) {
                        val row = items.optJSONObject(i)
                        val o = row?.optJSONObject("playlist")
                        if (o == null || o.optString("uuid").isEmpty()) continue
                        val square = o.optString("squareImage")
                        val wide = o.optString("image")
                        val cover = when {
                            square.isNotEmpty() && square != "null" -> tidalImage(square, "640x640")
                            wide.isNotEmpty() && wide != "null" -> tidalImage(wide, "640x428")
                            else -> ""
                        }
                        val creator = o.optJSONObject("creator")
                        out.put(
                            JSONObject().put("id", o.optString("uuid")).put("title", o.optString("title")).put("source", kind)
                                .put("owner", if (creator == null || creator.isNull("name")) "" else creator.optString("name"))
                                .put("artwork", if (cover.isEmpty()) "" else "server:$kind:$cover"),
                        )
                    }
                }
                if (items == null || items.length() < 50) break
            }
        } else if (kind == "jellyfin") {
            val items = jellyfin(c, "/Users/" + c.getString("user_id") + "/Items?IncludeItemTypes=Playlist&Recursive=true&SortBy=SortName")
                .optJSONArray("Items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i)
                    if (o == null || o.optString("MediaType", "Audio") == "Video") continue
                    val cover = o.optJSONObject("ImageTags")?.has("Primary") == true
                    out.put(
                        JSONObject().put("id", o.optString("Id")).put("title", o.optString("Name")).put("source", kind).put("owner", "")
                            .put("artwork", if (cover) "server:" + kind + ":" + o.optString("Id") else ""),
                    )
                }
            }
        } else if (kind == "subsonic") {
            val lists = subsonic(c, "getPlaylists", "").optJSONObject("playlists")
            val items = lists?.optJSONArray("playlist")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i) ?: continue
                    out.put(
                        JSONObject().put("id", o.optString("id")).put("title", o.optString("name")).put("source", kind)
                            .put("owner", o.optString("owner"))
                            .put("artwork", if (o.optString("coverArt").isEmpty()) "" else "server:" + kind + ":" + o.optString("coverArt")),
                    )
                }
            }
        } else {
            val items = plex(c, "/playlists?playlistType=audio", "").optJSONArray("Metadata")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i) ?: continue
                    var cover = o.optString("composite")
                    if (cover.isEmpty()) cover = o.optString("thumb")
                    out.put(
                        JSONObject().put("id", o.optString("ratingKey")).put("title", o.optString("title")).put("source", kind).put("owner", "")
                            .put("artwork", if (cover.isEmpty()) "" else "server:$kind:$cover"),
                    )
                }
            }
        }
        return out
    }

    @JvmStatic
    @Throws(Exception::class)
    fun playlist(context: Context, kind: String, id: String): MutableList<Track> {
        if (WebAccount.`is`(kind)) return WebMusic.playlist(context, kind, id)
        // An album opens the way a playlist does, its id named with `album:` before it.
        if (id.startsWith("album:")) return albumSongs(context, kind, id.substring(6))
        val c = need(context, kind)
        val found = LinkedHashMap<String, Track>()
        if (kind == "tidal") {
            for (start in 0 until MOST step 100) {
                val items = tidal(context, "/playlists/" + enc(id) + "/items", "&limit=100&offset=$start").optJSONArray("items")
                gather(items, kind, found)
                if (items == null || items.length() < 100) break
            }
        } else if (kind == "jellyfin") {
            gather(
                jellyfin(c, "/Playlists/" + enc(id) + "/Items?UserId=" + c.getString("user_id") + "&Fields=DateCreated").optJSONArray("Items"),
                kind,
                found,
            )
        } else if (kind == "subsonic") {
            val list = subsonic(c, "getPlaylist", "&id=" + enc(id)).optJSONObject("playlist")
            gather(list?.optJSONArray("entry"), kind, found)
        } else {
            gather(plex(c, "/playlists/" + enc(id) + "/items", "").optJSONArray("Metadata"), kind, found)
        }
        return ArrayList(found.values)
    }

    // ---- Playing and pictures ----------------------------------------------------------------------
    /** Where a song plays from. Jellyfin sends the file as it is when the phone can play it, else as MP3. */
    @JvmStatic
    @Throws(Exception::class)
    fun stream(context: Context, track: Track): String {
        if (track.source == "tidal") return tidalStream(context, track)
        if (WebAccount.`is`(track.source)) return WebMusic.preview(context, track)
        val c = need(context, track.source)
        val url = c.getString("url")
        // The most kilobits a second a server is asked to send: one that can convert a song sends it smaller.
        val asked = YouTubeAudio.quality(context)
        val most = when (asked) {
            "low" -> 96
            "normal" -> 192
            "high" -> 320
            else -> 0
        }
        // The listener may name the format instead: the file as it is, or one the server converts every song to.
        val format = format(context)
        val rate = when {
            most > 0 -> most
            format == "opus" -> 160
            format == "aac" -> 256
            else -> 320
        }
        if (track.source == "jellyfin" && format == "original") {
            return url + "/Audio/" + enc(track.id) + "/stream?static=true&api_key=" + enc(c.getString("token"))
        }
        if (track.source == "jellyfin" && format != "auto") {
            return url + "/Audio/" + enc(track.id) + "/stream." + (if (format == "opus") "ogg" else format) + "?audioCodec=" + format +
                "&audioBitRate=" + rate * 1000 + "&api_key=" + enc(c.getString("token"))
        }
        if (track.source == "subsonic" && format != "auto") {
            return url + "/rest/stream.view?id=" + enc(track.id) +
                (if (format == "original") "&format=raw" else "&format=$format&maxBitRate=$rate") + "&" + subsonicAuth(c)
        }
        if (track.source == "jellyfin") {
            return url + "/Audio/" + enc(track.id) + "/universal?UserId=" + c.getString("user_id") + "&DeviceId=" + c.optString("device") +
                "&MaxStreamingBitrate=" + (if (most > 0) most * 1000 else 140000000) +
                "&Container=mp3,aac,m4a%7Caac,m4a%7Calac,flac,ogg,opus,wav&TranscodingContainer=mp3&TranscodingProtocol=http&AudioCodec=mp3&api_key=" +
                enc(c.getString("token"))
        }
        if (track.source == "subsonic") {
            return url + "/rest/stream.view?id=" + enc(track.id) + (if (most > 0) "&maxBitRate=$most" else "") + "&" + subsonicAuth(c)
        }
        val bar = track.id.indexOf('|')
        if (bar < 0) throw IOException("no_part")
        return url + track.id.substring(bar + 1) + "?X-Plex-Token=" + enc(c.getString("token"))
    }

    /** A picture kept as "server:kind:reference" becomes its address on that server, or null. */
    @JvmStatic
    fun picture(context: Context, kept: String?, size: Int): String? {
        // Nothing kept is no picture, as any other failure here is.
        if (kept == null) return null
        try {
            val parts = kept.split(":", limit = 3)
            if (parts.size < 3 || parts[2].isEmpty()) return null
            if (parts[1] == "tidal") return if (parts[2].startsWith("https://resources.tidal.com/")) parts[2] else null
            if (WebAccount.`is`(parts[1])) return WebMusic.picture(parts[1], parts[2])
            val c = config(context, parts[1]) ?: return null
            val url = c.getString("url")
            val ref = parts[2]
            if (parts[1] == "jellyfin") return url + "/Items/" + enc(ref) + "/Images/Primary?maxWidth=" + size + "&quality=85"
            if (parts[1] == "subsonic") return url + "/rest/getCoverArt.view?id=" + enc(ref) + "&size=" + size + "&" + subsonicAuth(c)
            return url + "/photo/:/transcode?width=" + size + "&height=" + size + "&minSize=1&upscale=1&url=" + enc(ref) +
                "&X-Plex-Token=" + enc(c.getString("token"))
        } catch (e: Exception) {
            return null
        }
    }

    // ---- Writing back, lyrics and mixes ----------------------------------------------------------------
    // What the listener does in Sonora is told to their own server, as its own apps tell it: a favorite, a song
    // begun and a song heard to its end. The server's lyrics and its mix for a song are read from it too.

    /** One call that changes something on a server, by whatever method the server names for it. */
    private fun send(method: String, url: String, body: String?, headers: Map<String, String>): String {
        val uri = URI.create(url)
        val scheme = uri.scheme
        if ("https" != scheme && "http" != scheme) throw IllegalArgumentException("address")
        val connection = uri.toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 12000
        connection.readTimeout = 30000
        connection.requestMethod = method
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("User-Agent", "Sonora (Android)")
        for ((header, value) in headers) connection.setRequestProperty(header, value)
        try {
            // A POST or a PUT that says nothing still sends a body, an empty one, which is what servers expect of them.
            if (body != null || method == "POST" || method == "PUT") {
                connection.doOutput = true
                if (body != null) connection.setRequestProperty("Content-Type", "application/json")
                val bytes = (body ?: "").toByteArray(StandardCharsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { out -> out.write(bytes) }
            }
            val code = connection.responseCode
            if (code == 401 || code == 403) throw IOException("rejected")
            if (code >= 400) throw IOException("HTTP $code")
            return connection.inputStream.use { stream ->
                ByteArrayOutputStream().use { bytes ->
                    val buffer = ByteArray(16384)
                    var n = 0
                    while (stream != null && stream.read(buffer).also { n = it } != -1) {
                        if (bytes.size() + n > 4 * 1024 * 1024) throw IOException("response too large")
                        bytes.write(buffer, 0, n)
                    }
                    bytes.toString("UTF-8")
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun jellyfinHeaders(c: JSONObject): Map<String, String> =
        mapOf("Authorization" to jellyfinMark(c.optString("device"), c.getString("token")))

    private fun plexKey(track: Track): String {
        val bar = track.id.indexOf('|')
        return if (bar < 0) track.id else track.id.substring(0, bar)
    }

    private fun plexUrl(c: JSONObject, path: String): String =
        c.getString("url") + path + (if (path.contains("?")) "&" else "?") + "X-Plex-Token=" + enc(c.getString("token"))

    private fun plexHeaders(c: JSONObject): Map<String, String> =
        mapOf("X-Plex-Client-Identifier" to c.optString("client"), "X-Plex-Product" to "Sonora")

    /** Whether a source is one of the listener's own servers, which are the ones written back to here. */
    @JvmStatic
    fun own(source: String): Boolean = source == "jellyfin" || source == "plex" || source == "subsonic"

    /** Makes a song a favorite on its server, or no longer one: a star on Subsonic and Tidal, a favorite on Jellyfin, five stars on Plex. */
    @JvmStatic
    @Throws(Exception::class)
    fun favorite(context: Context, track: Track, on: Boolean) {
        if (track.source == "tidal") {
            tidalFavorite(context, track.id, on)
            return
        }
        val c = need(context, track.source)
        when (track.source) {
            "subsonic" -> subsonic(c, if (on) "star" else "unstar", "&id=" + enc(track.id))
            "jellyfin" -> send(
                if (on) "POST" else "DELETE",
                c.getString("url") + "/Users/" + c.getString("user_id") + "/FavoriteItems/" + enc(track.id),
                null,
                jellyfinHeaders(c),
            )
            "plex" -> send(
                "PUT",
                plexUrl(c, "/:/rate?key=" + enc(plexKey(track)) + "&identifier=com.plexapp.plugins.library&rating=" + (if (on) "10" else "-1")),
                null,
                plexHeaders(c),
            )
        }
    }

    /**
     * Tells a server a song has begun, or was heard to its end. The server counts the play and, where it is set
     * up to, passes it on to Last.fm or ListenBrainz itself: Sonora holds no scrobbling account of its own.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun played(context: Context, track: Track, finished: Boolean, length: Long) {
        val c = need(context, track.source)
        when (track.source) {
            "subsonic" -> subsonic(c, "scrobble", "&id=" + enc(track.id) + "&submission=" + finished + "&time=" + System.currentTimeMillis())
            "jellyfin" -> {
                val body = JSONObject().put("ItemId", track.id).put("PlayMethod", "DirectStream")
                if (finished) body.put("PositionTicks", maxOf(0L, length) * 10000)
                send(
                    "POST",
                    c.getString("url") + (if (finished) "/Sessions/Playing/Stopped" else "/Sessions/Playing"),
                    body.toString(),
                    jellyfinHeaders(c),
                )
            }
            "plex" -> if (finished) {
                send("GET", plexUrl(c, "/:/scrobble?key=" + enc(plexKey(track)) + "&identifier=com.plexapp.plugins.library"), null, plexHeaders(c))
            }
        }
    }

    private val LRC_TIME = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]")

    /** Lyrics from text: timed lines when it is LRC, each `[mm:ss.xx]` a line's start, and plain lines otherwise. */
    @JvmStatic
    @Throws(Exception::class)
    fun lrc(text: String): JSONObject {
        val starts = ArrayList<LongArray>()
        val timed = ArrayList<String>()
        val plain = JSONArray()
        // Java's split dropped the empty lines a text ends with, which this one keeps: an empty line adds nothing below.
        for (raw in text.replace("\r", "").split("\n")) {
            val at = LRC_TIME.matcher(raw)
            var end = 0
            val times = ArrayList<Long>()
            while (at.find() && at.start() == end) {
                val part: String? = at.group(3)
                val fraction = when {
                    part == null -> 0L
                    part.length == 1 -> part.toLong() * 100
                    part.length == 2 -> part.toLong() * 10
                    else -> part.toLong()
                }
                times.add(at.group(1)!!.toLong() * 60000 + at.group(2)!!.toLong() * 1000 + fraction)
                end = at.end()
            }
            val line = raw.substring(end).trimmed()
            for (time in times) {
                starts.add(longArrayOf(time, timed.size.toLong()))
                timed.add(line)
            }
            if (times.isEmpty() && raw.trimmed().isNotEmpty() && !raw.trimmed().matches(Regex("\\[[a-zA-Z#]+:.*\\]"))) {
                plain.put(JSONObject().put("start", 0).put("text", raw.trimmed()))
            }
        }
        val lines = JSONArray()
        if (starts.size >= 2) {
            starts.sortWith { a, b -> a[0].compareTo(b[0]) }
            for (start in starts) {
                val line = timed[start[1].toInt()]
                if (line.isNotEmpty()) lines.put(JSONObject().put("start", start[0]).put("text", line))
            }
            return JSONObject().put("synced", true).put("lines", lines)
        }
        return JSONObject().put("synced", false).put("lines", plain)
    }

    /**
     * A song's lyrics as its server keeps them, timed where the server has them timed. Null when the server has
     * none, or is too old to be asked, so the caller looks elsewhere.
     */
    @JvmStatic
    fun lyrics(context: Context, track: Track): JSONObject? {
        try {
            val c = need(context, track.source)
            when (track.source) {
                "jellyfin" -> {
                    val rows = JSONObject(send("GET", c.getString("url") + "/Audio/" + enc(track.id) + "/Lyrics", null, jellyfinHeaders(c)))
                        .optJSONArray("Lyrics")
                    val lines = JSONArray()
                    var synced = false
                    if (rows != null) {
                        for (i in 0 until rows.length()) {
                            val row = rows.optJSONObject(i)
                            if (row == null || row.optString("Text").trimmed().isEmpty()) continue
                            if (row.has("Start")) synced = true
                            lines.put(JSONObject().put("start", row.optLong("Start") / 10000).put("text", row.optString("Text").trimmed()))
                        }
                    }
                    return if (lines.length() == 0) null else JSONObject().put("synced", synced).put("lines", lines)
                }
                "subsonic" -> {
                    // Navidrome and other newer servers keep timed lyrics; the older call answers the words alone.
                    try {
                        val list = subsonic(c, "getLyricsBySongId", "&id=" + enc(track.id)).optJSONObject("lyricsList")
                        val all = list?.optJSONArray("structuredLyrics")
                        var best: JSONObject? = null
                        if (all != null) {
                            for (i in 0 until all.length()) {
                                val one = all.optJSONObject(i)
                                if (one != null && (best == null || (one.optBoolean("synced") && !best.optBoolean("synced")))) best = one
                            }
                        }
                        val rows = best?.optJSONArray("line")
                        val lines = JSONArray()
                        if (rows != null) {
                            for (i in 0 until rows.length()) {
                                val row = rows.optJSONObject(i)
                                if (row != null && row.optString("value").trimmed().isNotEmpty()) {
                                    lines.put(JSONObject().put("start", row.optLong("start")).put("text", row.optString("value").trimmed()))
                                }
                            }
                        }
                        // Lines were read out of the best one, so there is a best one here.
                        if (lines.length() > 0) return JSONObject().put("synced", best!!.optBoolean("synced")).put("lines", lines)
                    } catch (older: IOException) {
                    }
                    val words = subsonic(c, "getLyrics", "&artist=" + enc(track.artist) + "&title=" + enc(track.title)).optJSONObject("lyrics")
                    val text = if (words == null) "" else words.optString("value")
                    val read = if (text.trimmed().isEmpty()) null else lrc(text)
                    return if (read == null || read.getJSONArray("lines").length() == 0) null else read
                }
                "plex" -> {
                    // Plex keeps lyrics as one more stream of the song's file, beside its sound.
                    val page = plex(c, "/library/metadata/" + enc(plexKey(track)), "")
                    val songs = page.optJSONArray("Metadata")
                    val song = songs?.optJSONObject(0)
                    val media = song?.optJSONArray("Media")
                    if (media != null) {
                        for (m in 0 until media.length()) {
                            val parts = media.optJSONObject(m).optJSONArray("Part") ?: continue
                            for (p in 0 until parts.length()) {
                                val streams = parts.optJSONObject(p).optJSONArray("Stream") ?: continue
                                for (s in 0 until streams.length()) {
                                    val stream = streams.optJSONObject(s)
                                    val key = if (stream == null) "" else stream.optString("key")
                                    if (stream == null || stream.optInt("streamType") != 4 || !key.startsWith("/")) continue
                                    val read = lrc(
                                        send(
                                            "GET",
                                            plexUrl(c, key),
                                            null,
                                            mapOf(
                                                "X-Plex-Client-Identifier" to c.optString("client"),
                                                "X-Plex-Product" to "Sonora",
                                                "Accept" to "text/plain",
                                            ),
                                        ),
                                    )
                                    if (read.getJSONArray("lines").length() > 0) return read
                                }
                            }
                        }
                    }
                    return null
                }
            }
        } catch (e: Exception) {
            Log.w("Sonora", "server lyrics " + e.javaClass.simpleName)
        }
        return null
    }

    /** More songs like one of a Jellyfin server's, as the server's own Instant Mix picks them. */
    @JvmStatic
    @Throws(Exception::class)
    fun mix(context: Context, track: Track): MutableList<Track> {
        val c = need(context, "jellyfin")
        val found: MutableMap<String, Track> = LinkedHashMap()
        gather(
            jellyfin(c, "/Items/" + enc(track.id) + "/InstantMix?UserId=" + c.getString("user_id") + "&Limit=30&Fields=DateCreated").optJSONArray("Items"),
            "jellyfin",
            found,
        )
        found.remove(track.id)
        return ArrayList(found.values)
    }

    // ---- Playlists, made and changed -------------------------------------------------------------------
    private fun plexItem(c: JSONObject, track: Track): String {
        val machine = plex(c, "/", "").optString("machineIdentifier")
        if (machine.isEmpty()) throw IOException("no_machine")
        return "server://" + machine + "/com.plexapp.plugins.library/library/metadata/" + plexKey(track)
    }

    // ---- Tidal's playlists --------------------------------------------------------------------------
    /**
     * One call about a playlist on Tidal, answered with what it said and the ETag it named. A write carries the
     * ETag the playlist was last read with, which Tidal wants back before it changes anything; a playlist that
     * changed since answers 412, which is told apart here as "stale".
     */
    private fun tidalCall(context: Context, method: String, url: String, form: String?, document: String?, etag: String?): Tagged {
        var refusedToken: String? = null
        while (true) {
            val c = need(context, "tidal")
            val token = tidalToken(context, refusedToken)
            val connection = URI.create(url + (if (url.indexOf('?') < 0) "?" else "&") + "countryCode=" + enc(c.optString("country", "US")))
                .toURL().openConnection() as HttpURLConnection
            connection.connectTimeout = 12000
            connection.readTimeout = 30000
            try {
                connection.requestMethod = method
                connection.setRequestProperty("Authorization", "Bearer $token")
                connection.setRequestProperty("x-tidal-client-version", TIDAL_VERSION)
                if (document == null) connection.setRequestProperty("Accept", "application/json")
                if (etag != null) connection.setRequestProperty("If-None-Match", etag)
                val body = form ?: document
                if (body != null || method == "POST") {
                    connection.doOutput = true
                    connection.setRequestProperty(
                        "Content-Type",
                        if (document != null) "application/vnd.api+json" else "application/x-www-form-urlencoded",
                    )
                    val bytes = (body ?: "").toByteArray(StandardCharsets.UTF_8)
                    connection.setFixedLengthStreamingMode(bytes.size)
                    connection.outputStream.use { out -> out.write(bytes) }
                }
                val code = connection.responseCode
                val tag: String? = connection.getHeaderField("ETag")
                val bytes = ByteArrayOutputStream()
                (if (code >= 400) connection.errorStream else connection.inputStream).use { stream ->
                    val buffer = ByteArray(16384)
                    var n = 0
                    while (stream != null && stream.read(buffer).also { n = it } != -1) {
                        if (bytes.size() + n > 8 * 1024 * 1024) throw IOException("response too large")
                        bytes.write(buffer, 0, n)
                    }
                }
                if (code < 400) return Tagged(bytes.toString("UTF-8"), tag ?: "")
                // A refusal renews the token once, as a read does.
                if (code == 401 && refusedToken == null) {
                    refusedToken = token
                    continue
                }
                if (code == 412) throw IOException("stale")
                throw IOException(if (code == 401 || code == 403) "rejected" else "HTTP $code")
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun interface TidalWrite {
        fun run()
    }

    /**
     * Runs one write to a playlist, again after a growing wait while Tidal finds the playlist stale: changed in
     * between, made a moment ago, or written to a moment ago, since for a little while after a change Tidal's
     * reads all answer from before it. Each run reads the playlist afresh. The last run's failure is the edit's.
     */
    private fun tidalEdit(write: TidalWrite) {
        var attempt = 1
        while (true) {
            try {
                write.run()
                return
            } catch (e: IOException) {
                if (attempt >= 3 || "stale" != e.message) throw e
                Thread.sleep(1000L * attempt)
            }
            attempt++
        }
    }

    /**
     * The playlist as it stands, with the ETag every write to it has to carry. A playlist made a moment ago can be
     * missing for a moment, so a failed read counts as stale; only a refused sign-in is told as it is.
     */
    private fun tidalPlaylist(context: Context, id: String): Tagged {
        val answer = try {
            tidalCall(context, "GET", TIDAL_API + "/playlists/" + enc(id), null, null, null)
        } catch (e: IOException) {
            if ("rejected" == e.message) throw e
            throw IOException("stale")
        }
        if (answer.etag.isEmpty()) throw IOException("no_etag")
        return answer
    }

    private fun tidalCreate(context: Context, name: String): String {
        val id = JSONObject(
            tidalCall(
                context,
                "POST",
                TIDAL_API + "/users/" + enc(need(context, "tidal").getString("user_id")) + "/playlists",
                "title=" + enc(name) + "&description=",
                null,
                null,
            ).body,
        ).optString("uuid")
        if (id.isEmpty()) throw IOException("not_made")
        return id
    }

    /** Puts a song in a playlist. One it already holds is left as it is, as on the other services. */
    private fun tidalAdd(context: Context, id: String, song: String) {
        val form = "trackIds=" + enc(song) + "&onDupes=SKIP&onArtifactNotFound=SKIP"
        tidalEdit {
            tidalCall(context, "POST", TIDAL_API + "/playlists/" + enc(id) + "/items", form, null, tidalPlaylist(context, id).etag)
        }
    }

    /**
     * Takes every copy of a song out of a playlist, naming each by the id of its row rather than its place, as the
     * desktop does: Tidal applies a change a moment after answering for it, so a place read just after an edit can
     * name whatever song has moved into it. A song the listing does not show is taken for a stale listing.
     */
    private fun tidalRemove(context: Context, id: String, song: String) {
        tidalEdit {
            val data = JSONArray()
            for (start in 0 until MOST step 100) {
                val items = tidal(context, "/playlists/" + enc(id) + "/items", "&limit=100&offset=$start").optJSONArray("items")
                if (items != null) {
                    for (i in 0 until items.length()) {
                        val row = items.optJSONObject(i)
                        val o = row?.optJSONObject("item") ?: row
                        if (o != null && song == o.optLong("id").toString() && o.optString("itemUuid").isNotEmpty()) {
                            data.put(
                                JSONObject().put("id", song).put("type", "tracks")
                                    .put("meta", JSONObject().put("itemId", o.optString("itemUuid"))),
                            )
                        }
                    }
                }
                if (items == null || items.length() < 100) break
            }
            if (data.length() == 0) throw IOException("stale")
            tidalCall(
                context,
                "DELETE",
                "https://openapi.tidal.com/v2/playlists/" + enc(id) + "/relationships/items",
                null,
                JSONObject().put("data", data).toString(),
                null,
            )
        }
    }

    /** Sends the playlist's description back beside the new title, since Tidal may clear a description an edit leaves out. */
    private fun tidalRename(context: Context, id: String, name: String) {
        tidalEdit {
            val now = tidalPlaylist(context, id)
            val o = JSONObject(now.body)
            val about = if (o.isNull("description")) "" else o.optString("description")
            tidalCall(context, "POST", TIDAL_API + "/playlists/" + enc(id), "title=" + enc(name) + "&description=" + enc(about), null, now.etag)
        }
    }

    private fun tidalDelete(context: Context, id: String) {
        tidalEdit {
            tidalCall(context, "DELETE", TIDAL_API + "/playlists/" + enc(id), null, null, tidalPlaylist(context, id).etag)
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun createPlaylist(context: Context, kind: String, name: String, first: Track?): JSONObject {
        if (WebAccount.`is`(kind)) return WebMusic.createPlaylist(context, kind, name, first)
        val c = need(context, kind)
        var id = ""
        when (kind) {
            "tidal" -> {
                id = tidalCreate(context, name)
                if (first != null) tidalAdd(context, id, first.id)
            }
            "subsonic" -> {
                val made = subsonic(c, "createPlaylist", "&name=" + enc(name) + (if (first == null) "" else "&songId=" + enc(first.id)))
                    .optJSONObject("playlist")
                id = if (made == null) "" else made.optString("id")
                // An older server makes the playlist and says nothing of it: it is looked for by its name.
                if (id.isEmpty()) {
                    val lists = subsonic(c, "getPlaylists", "").optJSONObject("playlists")
                    val items = lists?.optJSONArray("playlist")
                    if (items != null) {
                        for (i in 0 until items.length()) {
                            val o = items.optJSONObject(i)
                            if (o != null && name == o.optString("name")) id = o.optString("id")
                        }
                    }
                }
            }
            "jellyfin" -> {
                val ids = JSONArray()
                if (first != null) ids.put(first.id)
                id = JSONObject(
                    send(
                        "POST",
                        c.getString("url") + "/Playlists",
                        JSONObject().put("Name", name).put("UserId", c.getString("user_id")).put("MediaType", "Audio").put("Ids", ids).toString(),
                        jellyfinHeaders(c),
                    ),
                ).optString("Id")
            }
            "plex" -> {
                if (first == null) throw IOException("needs_song")
                val page = JSONObject(
                    send(
                        "POST",
                        plexUrl(c, "/playlists?type=audio&smart=0&title=" + enc(name) + "&uri=" + enc(plexItem(c, first))),
                        null,
                        plexHeaders(c),
                    ),
                ).optJSONObject("MediaContainer")
                val made = page?.optJSONArray("Metadata")
                id = made?.optJSONObject(0)?.optString("ratingKey") ?: ""
            }
            else -> throw IOException("not_editable")
        }
        if (id.isEmpty()) throw IOException("not_made")
        return JSONObject().put("id", id).put("title", name).put("source", kind).put("owner", "").put("artwork", "")
    }

    @JvmStatic
    @Throws(Exception::class)
    fun playlistAdd(context: Context, kind: String, id: String, track: Track) {
        if (WebAccount.`is`(kind)) {
            WebMusic.playlistAdd(context, kind, id, track)
            return
        }
        val c = need(context, kind)
        when (kind) {
            "tidal" -> tidalAdd(context, id, track.id)
            "subsonic" -> subsonic(c, "updatePlaylist", "&playlistId=" + enc(id) + "&songIdToAdd=" + enc(track.id))
            "jellyfin" -> send(
                "POST",
                c.getString("url") + "/Playlists/" + enc(id) + "/Items?Ids=" + enc(track.id) + "&UserId=" + c.getString("user_id"),
                null,
                jellyfinHeaders(c),
            )
            "plex" -> send("PUT", plexUrl(c, "/playlists/" + enc(id) + "/items?uri=" + enc(plexItem(c, track))), null, plexHeaders(c))
            else -> throw IOException("not_editable")
        }
    }

    /** Takes a song out of a playlist: the first place it holds in it, found by reading the playlist as it stands now. */
    @JvmStatic
    @Throws(Exception::class)
    fun playlistRemove(context: Context, kind: String, id: String, track: Track) {
        if (WebAccount.`is`(kind)) {
            WebMusic.playlistRemove(context, kind, id, track)
            return
        }
        val c = need(context, kind)
        when (kind) {
            "tidal" -> {
                tidalRemove(context, id, track.id)
                return
            }
            "subsonic" -> {
                val list = subsonic(c, "getPlaylist", "&id=" + enc(id)).optJSONObject("playlist")
                val rows = list?.optJSONArray("entry")
                if (rows != null) {
                    for (i in 0 until rows.length()) {
                        if (track.id == rows.optJSONObject(i).optString("id")) {
                            subsonic(c, "updatePlaylist", "&playlistId=" + enc(id) + "&songIndexToRemove=" + i)
                            return
                        }
                    }
                }
            }
            "jellyfin" -> {
                val rows = jellyfin(c, "/Playlists/" + enc(id) + "/Items?UserId=" + c.getString("user_id")).optJSONArray("Items")
                if (rows != null) {
                    for (i in 0 until rows.length()) {
                        val row = rows.optJSONObject(i)
                        if (row != null && track.id == row.optString("Id") && row.optString("PlaylistItemId").isNotEmpty()) {
                            send(
                                "DELETE",
                                c.getString("url") + "/Playlists/" + enc(id) + "/Items?EntryIds=" + enc(row.optString("PlaylistItemId")),
                                null,
                                jellyfinHeaders(c),
                            )
                            return
                        }
                    }
                }
            }
            "plex" -> {
                val rows = plex(c, "/playlists/" + enc(id) + "/items", "").optJSONArray("Metadata")
                val key = plexKey(track)
                if (rows != null) {
                    for (i in 0 until rows.length()) {
                        val row = rows.optJSONObject(i)
                        if (row != null && key == row.optString("ratingKey") && row.optString("playlistItemID").isNotEmpty()) {
                            send(
                                "DELETE",
                                plexUrl(c, "/playlists/" + enc(id) + "/items/" + enc(row.optString("playlistItemID"))),
                                null,
                                plexHeaders(c),
                            )
                            return
                        }
                    }
                }
            }
            else -> throw IOException("not_editable")
        }
        throw IOException("not_in_playlist")
    }

    @JvmStatic
    @Throws(Exception::class)
    fun playlistRename(context: Context, kind: String, id: String, name: String) {
        if (WebAccount.`is`(kind)) {
            WebMusic.playlistRename(context, kind, id, name)
            return
        }
        val c = need(context, kind)
        when (kind) {
            "tidal" -> tidalRename(context, id, name)
            "subsonic" -> subsonic(c, "updatePlaylist", "&playlistId=" + enc(id) + "&name=" + enc(name))
            // Jellyfin 10.9 and later; an older server answers that it knows no such call.
            "jellyfin" -> send("POST", c.getString("url") + "/Playlists/" + enc(id), JSONObject().put("Name", name).toString(), jellyfinHeaders(c))
            "plex" -> send("PUT", plexUrl(c, "/playlists/" + enc(id) + "?title=" + enc(name)), null, plexHeaders(c))
            else -> throw IOException("not_editable")
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun playlistDelete(context: Context, kind: String, id: String) {
        if (WebAccount.`is`(kind)) {
            WebMusic.playlistDelete(context, kind, id)
            return
        }
        val c = need(context, kind)
        when (kind) {
            "tidal" -> tidalDelete(context, id)
            "subsonic" -> subsonic(c, "deletePlaylist", "&id=" + enc(id))
            "jellyfin" -> send("DELETE", c.getString("url") + "/Items/" + enc(id), null, jellyfinHeaders(c))
            "plex" -> send("DELETE", plexUrl(c, "/playlists/" + enc(id)), null, plexHeaders(c))
            else -> throw IOException("not_editable")
        }
    }

    // ---- Libraries, formats, stations and links -------------------------------------------------------
    /** The format a Jellyfin or Subsonic server is asked to send songs in: "auto", "original", "mp3", "aac" or "opus". */
    @JvmStatic
    fun format(context: Context): String {
        val asked = context.getSharedPreferences("view", 0).getString("server_format", "auto")
        return if (asked != null && listOf("auto", "original", "mp3", "aac", "opus").contains(asked)) asked else "auto"
    }

    /** A server's music libraries, each with its `id` and `name`. */
    @JvmStatic
    @Throws(Exception::class)
    fun libraries(context: Context, kind: String): JSONArray {
        val c = need(context, kind)
        val out = JSONArray()
        if (kind == "jellyfin") {
            val items = jellyfin(c, "/Users/" + c.getString("user_id") + "/Views").optJSONArray("Items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i)
                    if (o != null && o.optString("CollectionType") == "music") {
                        out.put(JSONObject().put("id", o.optString("Id")).put("name", o.optString("Name")))
                    }
                }
            }
        } else if (kind == "subsonic") {
            val folders = subsonic(c, "getMusicFolders", "").optJSONObject("musicFolders")
            val items = folders?.optJSONArray("musicFolder")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i)
                    if (o != null && o.optString("id").isNotEmpty()) {
                        out.put(JSONObject().put("id", o.optString("id")).put("name", o.optString("name")))
                    }
                }
            }
        } else {
            val items = plex(c, "/library/sections", "").optJSONArray("Directory")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i)
                    if (o != null && o.optString("type") == "artist") {
                        out.put(JSONObject().put("id", o.optString("key")).put("name", o.optString("title")))
                    }
                }
            }
        }
        return out
    }

    /** The libraries the listener chose to read from a server; none chosen means every one. */
    @JvmStatic
    fun chosen(context: Context, kind: String): MutableList<String> {
        val out = ArrayList<String>()
        val c = config(context, kind)
        val ids = c?.optJSONArray("libraries")
        if (ids != null) {
            for (i in 0 until ids.length()) {
                if (ids.optString(i).isNotEmpty()) out.add(ids.optString(i))
            }
        }
        return out
    }

    @JvmStatic
    @Synchronized
    @Throws(Exception::class)
    fun choose(context: Context, kind: String, ids: List<String>) {
        val c = need(context, kind)
        c.put("libraries", JSONArray(ids))
        keep(context, kind, c)
    }

    /** The internet radio stations a Subsonic server lists, each a song that plays from its address. */
    @JvmStatic
    @Throws(Exception::class)
    fun stations(context: Context): MutableList<Track> {
        val c = config(context, "subsonic") ?: return ArrayList()
        return stations(subsonic(c, "getInternetRadioStations", ""))
    }

    /** The stations in a Subsonic server's answer, each with the cover the server keeps for it, if any. */
    internal fun stations(answer: JSONObject): MutableList<Track> {
        val out = ArrayList<Track>()
        val items = answer.optJSONObject("internetRadioStations")?.optJSONArray("internetRadioStation") ?: return out
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val address = Radio.address(o.optString("streamUrl")) ?: continue
            // A station's source is radio, not the server, so its cover names the server it is on.
            val cover = if (o.isNull("coverArt")) "" else o.optString("coverArt").trim()
            val artwork = if (cover.isEmpty()) "" else "server:subsonic:$cover"
            out.add(Track(address, o.optString("name"), "", "", Radio.SOURCE, 0, artwork))
        }
        return out
    }

    /** A link anyone can open to a song on a Subsonic server, made by the server when it lets songs be shared. */
    @JvmStatic
    @Throws(Exception::class)
    fun share(context: Context, track: Track): String {
        val c = need(context, "subsonic")
        val shares = subsonic(c, "createShare", "&id=" + enc(track.id)).optJSONObject("shares")
        val made = shares?.optJSONArray("share")?.optJSONObject(0)
        val link = if (made == null) "" else made.optString("url")
        if (link.isEmpty()) throw IOException("no_share")
        return link
    }

    // ---- Plex, signed in at plex.tv ----------------------------------------------------------------
    private fun plexId(client: String): Map<String, String> = mapOf("X-Plex-Client-Identifier" to client, "X-Plex-Product" to "Sonora")

    /** Asks plex.tv for a code this phone is approved with in the browser; no password is typed in Sonora. */
    @JvmStatic
    @Throws(Exception::class)
    fun plexBegin(): JSONObject {
        val client = random()
        val pin = JSONObject(request("https://plex.tv/api/v2/pins?strong=true", "", "application/x-www-form-urlencoded", plexId(client)))
        if (pin.optString("code").isEmpty() || pin.optLong("id") <= 0) throw IOException("plex_pin")
        return JSONObject().put("id", pin.optLong("id")).put("code", pin.optString("code")).put("client", client)
            .put("expires", pin.optInt("expiresIn", 900))
    }

    /** Where the code is approved, with the code already filled in. */
    @JvmStatic
    @Throws(Exception::class)
    fun plexLink(pin: JSONObject): String =
        "https://app.plex.tv/auth#?clientID=" + enc(pin.optString("client")) + "&code=" + enc(pin.optString("code")) +
            "&context%5Bdevice%5D%5Bproduct%5D=Sonora"

    /**
     * Waits until the code is approved, then names the account's servers: each with its `name`, the `token` it
     * takes and the `uris` it may be reached at, those that go through Plex's relay last. Throws "cancelled" or
     * "expired".
     */
    @JvmStatic
    @Throws(Exception::class)
    fun plexFinish(pin: JSONObject, cancelled: AtomicBoolean): JSONArray {
        val until = System.currentTimeMillis() + Math.min(1800, Math.max(60, pin.optInt("expires", 900))) * 1000L
        var token = ""
        while (token.isEmpty()) {
            if (cancelled.get()) throw IOException("cancelled")
            if (System.currentTimeMillis() > until) throw IOException("expired")
            Thread.sleep(2000)
            try {
                val now = JSONObject(request("https://plex.tv/api/v2/pins/" + pin.optLong("id"), null, null, plexId(pin.optString("client"))))
                token = if (now.isNull("authToken")) "" else now.optString("authToken")
            } catch (e: IOException) {
                if ("HTTP 404" == e.message) throw IOException("expired")
            }
        }
        val headers = HashMap(plexId(pin.optString("client")))
        headers["X-Plex-Token"] = token
        val found = JSONArray(request("https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1", null, null, headers))
        val servers = JSONArray()
        for (i in 0 until found.length()) {
            val r = found.optJSONObject(i)
            if (r == null || !("," + r.optString("provides") + ",").contains(",server,")) continue
            val connections = r.optJSONArray("connections")
            val direct = ArrayList<String>()
            val relayed = ArrayList<String>()
            if (connections != null) {
                for (n in 0 until connections.length()) {
                    val one = connections.optJSONObject(n)
                    if (one == null || one.optString("uri").isEmpty()) continue
                    (if (one.optBoolean("relay")) relayed else direct).add(one.optString("uri"))
                }
            }
            direct.addAll(relayed)
            val own = r.optString("accessToken")
            servers.put(
                JSONObject().put("name", r.optString("name")).put("token", if (own.isEmpty()) token else own)
                    .put("uris", JSONArray(direct)).put("client", pin.optString("client")),
            )
        }
        return servers
    }

    /** Keeps the first of a found server's addresses that answers. Throws "unreachable" when none does. */
    @JvmStatic
    @Throws(Exception::class)
    fun plexUse(context: Context, server: JSONObject) {
        val uris = server.optJSONArray("uris")
        if (uris != null) {
            for (i in 0 until uris.length()) {
                val config = JSONObject().put("url", uris.optString(i)).put("user", server.optString("name"))
                    .put("token", server.optString("token")).put("client", server.optString("client"))
                try {
                    plex(config, "/library/sections", "")
                    keep(context, "plex", config)
                    return
                } catch (next: Exception) {
                }
            }
        }
        throw IOException("unreachable")
    }

    // ---- Albums and artists ------------------------------------------------------------------------
    private fun head(rows: JSONArray?): JSONObject? = rows?.optJSONObject(0)

    /** The album a song is on and its first artist, asked of the server since a kept song holds neither id. */
    @JvmStatic
    @Throws(Exception::class)
    fun about(context: Context, track: Track): Catalog.Ref {
        val kind = track.source
        val c = need(context, kind)
        val ref = Catalog.Ref()
        when (kind) {
            "tidal" -> {
                val o = tidal(context, "/tracks/" + enc(track.id), "")
                val album = o.optJSONObject("album")
                val artist = head(o.optJSONArray("artists")) ?: o.optJSONObject("artist")
                if (album != null && album.optLong("id") > 0) {
                    ref.album = "album:" + album.optLong("id")
                    ref.albumTitle = album.optString("title")
                    val cover = if (album.isNull("cover")) "" else album.optString("cover")
                    ref.albumArt = if (cover.isEmpty()) "" else "server:tidal:" + tidalImage(cover, "640x640")
                }
                if (artist != null && artist.optLong("id") > 0) {
                    ref.artist = artist.optLong("id").toString()
                    ref.artistName = artist.optString("name")
                }
            }
            "jellyfin" -> {
                val o = jellyfin(c, "/Users/" + c.getString("user_id") + "/Items/" + enc(track.id))
                if (o.optString("AlbumId").isNotEmpty()) {
                    ref.album = "album:" + o.optString("AlbumId")
                    ref.albumTitle = o.optString("Album")
                    ref.albumArt = if (o.optString("AlbumPrimaryImageTag").isEmpty()) "" else "server:jellyfin:" + o.optString("AlbumId")
                }
                val artist = head(o.optJSONArray("ArtistItems")) ?: head(o.optJSONArray("AlbumArtists"))
                if (artist != null) {
                    ref.artist = artist.optString("Id")
                    ref.artistName = artist.optString("Name")
                }
            }
            "subsonic" -> {
                val o = subsonic(c, "getSong", "&id=" + enc(track.id)).optJSONObject("song")
                if (o != null) {
                    if (o.optString("albumId").isNotEmpty()) {
                        ref.album = "album:" + o.optString("albumId")
                        ref.albumTitle = o.optString("album")
                        ref.albumArt = if (o.optString("coverArt").isEmpty()) "" else "server:subsonic:" + o.optString("coverArt")
                    }
                    ref.artist = o.optString("artistId")
                    ref.artistName = o.optString("artist")
                }
            }
            "plex" -> {
                val o = head(plex(c, "/library/metadata/" + enc(plexKey(track)), "").optJSONArray("Metadata"))
                if (o != null) {
                    if (o.optString("parentRatingKey").isNotEmpty()) {
                        ref.album = "album:" + o.optString("parentRatingKey")
                        ref.albumTitle = o.optString("parentTitle")
                        ref.albumArt = if (o.optString("parentThumb").isEmpty()) "" else "server:plex:" + o.optString("parentThumb")
                    }
                    ref.artist = o.optString("grandparentRatingKey")
                    ref.artistName = o.optString("grandparentTitle")
                }
            }
            else -> throw IOException("no_catalog")
        }
        return ref
    }

    /** An album's songs in its own order. */
    private fun albumSongs(context: Context, kind: String, id: String): MutableList<Track> {
        val c = need(context, kind)
        val found = LinkedHashMap<String, Track>()
        when (kind) {
            "tidal" -> gather(tidal(context, "/albums/" + enc(id) + "/tracks", "&limit=100").optJSONArray("items"), kind, found)
            "jellyfin" -> gather(
                jellyfin(
                    c,
                    "/Users/" + c.getString("user_id") + "/Items?ParentId=" + enc(id) +
                        "&IncludeItemTypes=Audio&Recursive=true&SortBy=ParentIndexNumber,IndexNumber,SortName&Fields=DateCreated",
                ).optJSONArray("Items"),
                kind,
                found,
            )
            "subsonic" -> {
                val album = subsonic(c, "getAlbum", "&id=" + enc(id)).optJSONObject("album")
                gather(album?.optJSONArray("song"), kind, found)
            }
            "plex" -> gather(plex(c, "/library/metadata/" + enc(id) + "/children", "").optJSONArray("Metadata"), kind, found)
            else -> throw IOException("no_catalog")
        }
        return ArrayList(found.values)
    }

    /** An artist's page: the songs most played, where the server keeps count, and every album. */
    @JvmStatic
    @Throws(Exception::class)
    fun artist(context: Context, kind: String, id: String, name: String): Catalog.Page {
        val c = need(context, kind)
        val page = Catalog.Page()
        page.name = name
        val found = LinkedHashMap<String, Track>()
        if (id.isEmpty()) throw IOException("artist_id")
        when (kind) {
            "tidal" -> {
                val o = tidal(context, "/artists/" + enc(id), "")
                if (o.optString("name").isNotEmpty()) page.name = o.optString("name")
                val picture = if (o.isNull("picture")) "" else o.optString("picture")
                page.artwork = if (picture.isEmpty()) "" else "server:tidal:" + tidalImage(picture, "750x750")
                gather(tidal(context, "/artists/" + enc(id) + "/toptracks", "&limit=30").optJSONArray("items"), kind, found)
                val albums = tidal(context, "/artists/" + enc(id) + "/albums", "&limit=50").optJSONArray("items")
                if (albums != null) {
                    for (i in 0 until albums.length()) {
                        val a = albums.optJSONObject(i)
                        if (a == null || a.optLong("id") <= 0) continue
                        val cover = if (a.isNull("cover")) "" else a.optString("cover")
                        page.albums.put(
                            Catalog.card(
                                kind,
                                "album:" + a.optLong("id"),
                                a.optString("title"),
                                Catalog.year(a.optString("releaseDate")),
                                if (cover.isEmpty()) "" else "server:tidal:" + tidalImage(cover, "640x640"),
                            ),
                        )
                    }
                }
            }
            "jellyfin" -> {
                val user = c.getString("user_id")
                page.artwork = "server:jellyfin:$id"
                gather(
                    jellyfin(
                        c,
                        "/Users/" + user + "/Items?ArtistIds=" + enc(id) +
                            "&IncludeItemTypes=Audio&Recursive=true&SortBy=PlayCount,SortName&SortOrder=Descending&Limit=50&Fields=DateCreated",
                    ).optJSONArray("Items"),
                    kind,
                    found,
                )
                val albums = jellyfin(
                    c,
                    "/Users/" + user + "/Items?AlbumArtistIds=" + enc(id) +
                        "&IncludeItemTypes=MusicAlbum&Recursive=true&SortBy=ProductionYear,SortName&SortOrder=Descending",
                ).optJSONArray("Items")
                if (albums != null) {
                    for (i in 0 until albums.length()) {
                        val a = albums.optJSONObject(i)
                        if (a == null || a.optString("Id").isEmpty()) continue
                        val cover = a.optJSONObject("ImageTags")?.has("Primary") == true
                        page.albums.put(
                            Catalog.card(
                                kind,
                                "album:" + a.optString("Id"),
                                a.optString("Name"),
                                if (a.optInt("ProductionYear") > 0) a.optInt("ProductionYear").toString() else "",
                                if (cover) "server:jellyfin:" + a.optString("Id") else "",
                            ),
                        )
                    }
                }
            }
            "subsonic" -> {
                val o = subsonic(c, "getArtist", "&id=" + enc(id)).optJSONObject("artist")
                val albums = o?.optJSONArray("album")
                if (o != null) {
                    if (o.optString("name").isNotEmpty()) page.name = o.optString("name")
                    page.artwork = if (o.optString("coverArt").isEmpty()) "" else "server:subsonic:" + o.optString("coverArt")
                }
                if (albums != null) {
                    for (i in 0 until albums.length()) {
                        val a = albums.optJSONObject(i)
                        if (a == null || a.optString("id").isEmpty()) continue
                        page.albums.put(
                            Catalog.card(
                                kind,
                                "album:" + a.optString("id"),
                                a.optString("name"),
                                if (a.optInt("year") > 0) a.optInt("year").toString() else "",
                                if (a.optString("coverArt").isEmpty()) "" else "server:subsonic:" + a.optString("coverArt"),
                            ),
                        )
                    }
                }
                try {
                    val top = subsonic(c, "getTopSongs", "&artist=" + enc(page.name) + "&count=30").optJSONObject("topSongs")
                    gather(top?.optJSONArray("song"), kind, found)
                } catch (unranked: Exception) {
                }
                // A server with no chart to go by answers nothing: the first albums' songs are listed instead.
                val unranked = found.isEmpty()
                if (unranked && albums != null) {
                    for (i in 0 until albums.length()) {
                        if (i >= 6 || found.size >= 80) break
                        val a = albums.optJSONObject(i)
                        if (a == null || a.optString("id").isEmpty()) continue
                        val album = subsonic(c, "getAlbum", "&id=" + enc(a.optString("id"))).optJSONObject("album")
                        gather(album?.optJSONArray("song"), kind, found)
                    }
                }
            }
            "plex" -> {
                val o = head(plex(c, "/library/metadata/" + enc(id), "").optJSONArray("Metadata"))
                if (o != null) {
                    if (o.optString("title").isNotEmpty()) page.name = o.optString("title")
                    page.artwork = if (o.optString("thumb").isEmpty()) "" else "server:plex:" + o.optString("thumb")
                }
                val albums = plex(c, "/library/metadata/" + enc(id) + "/children", "").optJSONArray("Metadata")
                if (albums != null) {
                    for (i in 0 until albums.length()) {
                        val a = albums.optJSONObject(i)
                        if (a == null || a.optString("ratingKey").isEmpty() || a.optString("type", "album") != "album") continue
                        page.albums.put(
                            Catalog.card(
                                kind,
                                "album:" + a.optString("ratingKey"),
                                a.optString("title"),
                                if (a.optInt("year") > 0) a.optInt("year").toString() else "",
                                if (a.optString("thumb").isEmpty()) "" else "server:plex:" + a.optString("thumb"),
                            ),
                        )
                    }
                }
                val leaves = plex(c, "/library/metadata/" + enc(id) + "/allLeaves", "").optJSONArray("Metadata")
                val rows = ArrayList<JSONObject>()
                if (leaves != null) {
                    for (i in 0 until leaves.length()) {
                        val row = leaves.optJSONObject(i)
                        if (row != null) rows.add(row)
                    }
                }
                rows.sortWith(Comparator.comparingInt { row: JSONObject -> -row.optInt("viewCount") })
                val most = JSONArray()
                for (i in 0 until minOf(rows.size, 60)) most.put(rows[i])
                gather(most, kind, found)
            }
            else -> throw IOException("no_catalog")
        }
        page.songs.addAll(found.values)
        return page
    }
}
