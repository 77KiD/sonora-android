// Track and Catalog are still Java classes without a modifier, which Kotlin counts as less visible than the
// public functions here that take and give them. Once both are Kotlin this line has nothing left to silence.
@file:Suppress("EXPOSED_PARAMETER_TYPE", "EXPOSED_FUNCTION_RETURN_TYPE")

package org.sonora.personal

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Spotify through its published Web API, as the app the user registered themselves: they give that app's Client ID,
 * sign in on Spotify's site with PKCE (no client secret exists on the phone), and the library is read with the
 * token that comes back. While a Client ID is set nothing of Spotify's is reached any other way. The Client ID is
 * not a secret; tokens are kept encrypted and are never logged.
 */
object SpotifyWeb {
    const val REDIRECT = "sonora://spotify-callback"
    private const val AUTHORIZE = "https://accounts.spotify.com/authorize"
    private const val TOKEN = "https://accounts.spotify.com/api/token"
    private const val API = "https://api.spotify.com/v1"
    private const val SCOPES =
        "user-library-read user-library-modify playlist-read-private playlist-read-collaborative playlist-modify-private playlist-modify-public user-read-recently-played user-top-read user-read-playback-state user-modify-playback-state"

    // Kept apart from the encrypted sign in, which clears its own file whole when it is dropped.
    private const val PREFS = "spotify_client"
    private const val CLIENT = "client_id"
    private val RENEWING = Any()
    private var grant: JSONObject? = null
    private var read = false
    private var verifier = ""
    private var state = ""

    /** The id of a song, an album or an artist as Spotify writes it, without the `spotify:…:` before it. */
    private val BARE_ID = Regex("[A-Za-z0-9]{22}")

    /** What a call was answered with: the HTTP status, the body, and the Retry-After header or "". */
    private class Answer(val code: Int, val text: String, val wait: String)

    @JvmStatic
    fun clientId(context: Context): String = context.getSharedPreferences(PREFS, 0).getString(CLIENT, "") ?: ""

    /** Whether Spotify is used as the user's own registered app. */
    @JvmStatic
    fun enabled(context: Context): Boolean = !clientId(context).isEmpty()

    @JvmStatic
    fun valid(id: String): Boolean = id.matches(Regex("[0-9a-f]{32}"))

    /** Sets or clears the Client ID; a sign in made as another app is of no use to this one, so it is dropped. */
    @JvmStatic
    fun use(context: Context, id: String) {
        context.getSharedPreferences(PREFS, 0).edit().putString(CLIENT, id).apply()
        forget(context)
    }

    @JvmStatic
    @Synchronized
    private fun grant(context: Context): JSONObject? {
        if (!read) {
            read = true
            try {
                val text = SecureStore(context, "spotify_web").read()
                grant = if (text == null) null else JSONObject(text)
            } catch (e: Exception) {
                grant = null
            }
        }
        return grant
    }

    @JvmStatic
    @Synchronized
    @Throws(Exception::class)
    private fun keep(context: Context, value: JSONObject) {
        SecureStore(context, "spotify_web").save(value.toString())
        grant = value
        read = true
    }

    @JvmStatic
    @Synchronized
    fun forget(context: Context) {
        SecureStore(context, "spotify_web").clear()
        grant = null
        read = true
    }

    @JvmStatic
    fun ready(context: Context): Boolean = enabled(context) && grant(context) != null

    @JvmStatic
    fun name(context: Context): String {
        val g = grant(context)
        return if (g == null) "" else g.optString("name")
    }

    @Throws(Exception::class)
    private fun enc(text: String): String = URLEncoder.encode(text, "UTF-8")

    private fun random(bytes: Int): String {
        val b = ByteArray(bytes)
        SecureRandom().nextBytes(b)
        return Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    /** The page on Spotify's site where the user signs in and allows the app to read their library. */
    @JvmStatic
    @Synchronized
    @Throws(Exception::class)
    fun authorizeUrl(context: Context): String {
        verifier = random(48)
        state = random(16)
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
        )
        return AUTHORIZE + "?response_type=code&client_id=" + enc(clientId(context)) + "&redirect_uri=" + enc(REDIRECT) +
            "&scope=" + enc(SCOPES) + "&code_challenge_method=S256&code_challenge=" + challenge + "&state=" + state
    }

    @JvmStatic
    fun isRedirect(uri: Uri): Boolean = "sonora" == uri.scheme && "spotify-callback" == uri.host

    /** Trades the code Spotify sent back for the tokens. Throws "cancelled" when the user refused, "rejected" when Spotify did. */
    @JvmStatic
    @Throws(Exception::class)
    fun finish(context: Context, redirect: Uri) {
        val expected: String
        val proof: String
        synchronized(SpotifyWeb::class.java) {
            expected = state
            proof = verifier
            state = ""
            verifier = ""
        }
        if (redirect.getQueryParameter("error") != null) throw IOException("cancelled")
        val code = redirect.getQueryParameter("code")
        if (code == null || expected.isEmpty() || expected != redirect.getQueryParameter("state")) throw IOException("rejected")
        val answer = exchange(
            TOKEN,
            "grant_type=authorization_code&code=" + enc(code) + "&redirect_uri=" + enc(REDIRECT) +
                "&client_id=" + enc(clientId(context)) + "&code_verifier=" + enc(proof),
            null
        )
        val token = json(answer)
        if (answer.code >= 400 || token.optString("access_token").isEmpty() || token.optString("refresh_token").isEmpty()) {
            throw IOException(if (answer.code >= 500) "HTTP ${answer.code}" else "rejected")
        }
        keep(
            context,
            JSONObject()
                .put("access", token.getString("access_token"))
                .put("refresh", token.getString("refresh_token"))
                .put("expires", System.currentTimeMillis() + token.optLong("expires_in", 3600) * 1000)
                .put("name", "")
        )
        try {
            val me = get(context, "/me")
            var shown = if (me.isNull("display_name")) "" else me.optString("display_name")
            if (shown.isEmpty()) shown = me.optString("id")
            keep(context, JSONObject(grant(context)!!.toString()).put("name", shown))
        } catch (unnamed: Exception) {
        }
    }

    @Throws(Exception::class)
    private fun token(context: Context, refused: String?): String {
        synchronized(RENEWING) {
            val g = grant(context) ?: throw IOException("signed_out")
            if (System.currentTimeMillis() + 60000 < g.optLong("expires") && g.optString("access") != refused) {
                return g.getString("access")
            }
            val answer = exchange(
                TOKEN,
                "grant_type=refresh_token&refresh_token=" + enc(g.getString("refresh")) + "&client_id=" + enc(clientId(context)),
                null
            )
            val token = json(answer)
            if (answer.code >= 400 || token.optString("access_token").isEmpty()) {
                // Spotify no longer honours the sign in: it is dropped, so the app asks for a new one.
                if ("invalid_grant" == token.optString("error") || "invalid_client" == token.optString("error")) {
                    forget(context)
                    throw IOException("signed_out")
                }
                throw IOException("HTTP ${answer.code}")
            }
            val refresh = token.optString("refresh_token")
            val renewed = JSONObject(g.toString())
                .put("access", token.getString("access_token"))
                .put("refresh", if (refresh.isEmpty()) g.getString("refresh") else refresh)
                .put("expires", System.currentTimeMillis() + token.optLong("expires_in", 3600) * 1000)
            keep(context, renewed)
            return renewed.getString("access")
        }
    }

    @Throws(Exception::class)
    private fun exchange(url: String, form: String?, bearer: String?): Answer {
        val connection = URI.create(url).toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 12000
        connection.readTimeout = 30000
        connection.setRequestProperty("Accept", "application/json")
        if (bearer != null) connection.setRequestProperty("Authorization", "Bearer $bearer")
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
            val stream: InputStream? = if (code >= 400) connection.errorStream else connection.inputStream
            stream.use { input ->
                val buffer = ByteArray(16384)
                while (input != null) {
                    val n = input.read(buffer)
                    if (n == -1) break
                    if (bytes.size() + n > 32 * 1024 * 1024) throw IOException("response too large")
                    bytes.write(buffer, 0, n)
                }
            }
            val wait = connection.getHeaderField("Retry-After")
            return Answer(code, bytes.toString("UTF-8"), wait ?: "")
        } finally {
            connection.disconnect()
        }
    }

    private fun json(answer: Answer): JSONObject =
        try {
            JSONObject(answer.text)
        } catch (e: Exception) {
            JSONObject()
        }

    /**
     * One call that changes something on the account. A sign in from before Sonora asked for the right to change
     * it is refused, which the caller hears as "rejected": signing in to Spotify again grants it.
     */
    @Throws(Exception::class)
    private fun send(context: Context, method: String, path: String, body: JSONObject?): JSONObject {
        var refused: String? = null
        while (true) {
            val token = token(context, refused)
            val connection = URI.create(API + path).toURL().openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 12000
                connection.readTimeout = 30000
                connection.requestMethod = method
                connection.setRequestProperty("Authorization", "Bearer $token")
                connection.setRequestProperty("Accept", "application/json")
                if (body != null || method != "DELETE") {
                    val bytes = (if (body == null) "" else body.toString()).toByteArray(StandardCharsets.UTF_8)
                    connection.doOutput = true
                    if (body != null) connection.setRequestProperty("Content-Type", "application/json")
                    connection.setFixedLengthStreamingMode(bytes.size)
                    connection.outputStream.use { out -> out.write(bytes) }
                }
                val code = connection.responseCode
                if (code == 401 && refused == null) {
                    refused = token
                    continue
                }
                // What was asked and how it was answered, without the ids in it, so a change that did not take can be told from one that did.
                val mark = path.indexOf('?')
                val asked = (if (mark < 0) path else path.substring(0, mark)).replace(BARE_ID, "*")
                Log.i("Sonora", "spotify $method $asked $code")
                if (code >= 400) throw Refused(if (code == 401 || code == 403) "rejected" else "HTTP $code", code)
                val bytes = ByteArrayOutputStream()
                val stream: InputStream? = connection.inputStream
                stream.use { input ->
                    val buffer = ByteArray(8192)
                    while (input != null) {
                        val n = input.read(buffer)
                        if (n == -1 || bytes.size() >= (1 shl 20)) break
                        bytes.write(buffer, 0, n)
                    }
                }
                val text = bytes.toString("UTF-8").trim { it <= ' ' }
                return try {
                    if (text.isEmpty()) JSONObject() else JSONObject(text)
                } catch (notJson: JSONException) {
                    JSONObject()
                }
            } finally {
                connection.disconnect()
            }
        }
    }

    /** A change Spotify answered with an error, with the HTTP status it gave, for a caller that tells them apart. */
    class Refused(message: String, @JvmField val code: Int) : IOException(message)

    /** The HTTP status Spotify refused a change with, or 0 when it was not answered at all. */
    @JvmStatic
    fun status(e: Exception?): Int = if (e is Refused) e.code else 0

    /** Saves a song to the account's Liked Songs, or takes it out. */
    @JvmStatic
    @Throws(Exception::class)
    fun saved(context: Context, uri: String, on: Boolean) {
        val id = if (uri.startsWith("spotify:track:")) uri.substring(14) else uri
        if (!id.matches(BARE_ID)) return
        send(context, if (on) "PUT" else "DELETE", "/me/library?uris=" + enc("spotify:track:$id"), null)
    }

    @Throws(Exception::class)
    private fun bare(playlist: String): String {
        val id = if (playlist.startsWith("spotify:playlist:")) playlist.substring(17) else playlist
        if (!id.matches(Regex("[A-Za-z0-9]{1,64}"))) throw IOException("playlist_id")
        return id
    }

    @JvmStatic
    @Throws(Exception::class)
    fun createPlaylist(context: Context, name: String?): JSONObject {
        val made = send(context, "POST", "/me/playlists", JSONObject().put("name", name).put("public", false))
        if (made.optString("id").isEmpty()) throw IOException("not_made")
        val owner = made.optJSONObject("owner")
        return JSONObject()
            .put("id", "spotify:playlist:" + made.optString("id"))
            .put("title", made.optString("name", name))
            .put("source", "spotify")
            .put("owner", if (owner == null || owner.isNull("display_name")) "" else owner.optString("display_name"))
            .put("artwork", "")
    }

    @JvmStatic
    @Throws(Exception::class)
    fun playlistAdd(context: Context, playlist: String, uri: String) {
        send(context, "POST", "/playlists/" + bare(playlist) + "/items", JSONObject().put("uris", JSONArray().put(uri)))
    }

    /** Takes a song out of a playlist: every place it holds in it, which is how Spotify removes by name. */
    @JvmStatic
    @Throws(Exception::class)
    fun playlistRemove(context: Context, playlist: String, uri: String) {
        send(
            context,
            "DELETE",
            "/playlists/" + bare(playlist) + "/items",
            JSONObject().put("items", JSONArray().put(JSONObject().put("uri", uri)))
        )
    }

    @JvmStatic
    @Throws(Exception::class)
    fun playlistRename(context: Context, playlist: String, name: String?) {
        send(context, "PUT", "/playlists/" + bare(playlist), JSONObject().put("name", name))
    }

    @JvmStatic
    @Throws(Exception::class)
    fun playlistDelete(context: Context, playlist: String) {
        send(context, "DELETE", "/me/library?uris=" + enc("spotify:playlist:" + bare(playlist)), null)
    }

    // ---- Albums and artists ------------------------------------------------------------------------
    private fun image(o: JSONObject?): String {
        val images = o?.optJSONArray("images")
        val first = images?.optJSONObject(0)
        return if (first == null) "" else first.optString("url")
    }

    /** The album a song is on and its first artist, which a song kept in the library does not carry the ids of. */
    @JvmStatic
    @Throws(Exception::class)
    fun about(context: Context, track: Track): Catalog.Ref {
        val id = if (track.id.startsWith("spotify:track:")) track.id.substring(14) else track.id
        if (!id.matches(BARE_ID)) throw IOException("track_id")
        val o = get(context, "/tracks/$id")
        val album = o.optJSONObject("album")
        val artists = o.optJSONArray("artists")
        val artist = artists?.optJSONObject(0)
        val ref = Catalog.Ref()
        if (album != null && !album.optString("id").isEmpty()) {
            ref.album = "spotify:album:" + album.optString("id")
            ref.albumTitle = album.optString("name")
            ref.albumArt = image(album)
        }
        if (artist != null && !artist.optString("id").isEmpty()) {
            ref.artist = artist.optString("id")
            ref.artistName = artist.optString("name")
        }
        return ref
    }

    private fun by(song: JSONObject?, artist: String): Boolean {
        val names = song?.optJSONArray("artists") ?: return false
        for (i in 0 until names.length()) {
            val one = names.optJSONObject(i)
            if (one != null && artist == one.optString("id")) return true
        }
        return false
    }

    @JvmStatic
    @Throws(Exception::class)
    fun artist(context: Context, id: String, name: String?): Catalog.Page {
        if (!id.matches(BARE_ID)) throw IOException("artist_id")
        val page = Catalog.Page()
        val o = get(context, "/artists/$id")
        page.name = o.optString("name", name)
        page.artwork = image(o)
        for (offset in 0 until 30 step 10) {
            val list = get(context, "/artists/$id/albums?include_groups=album,single&limit=10&offset=$offset")
            val items = list.optJSONArray("items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val a = items.optJSONObject(i)
                    if (a == null || a.optString("id").isEmpty()) continue
                    page.albums.put(
                        Catalog.card(
                            "spotify",
                            "spotify:album:" + a.optString("id"),
                            a.optString("name"),
                            Catalog.year(a.optString("release_date")),
                            image(a)
                        )
                    )
                }
            }
            if (items == null || items.length() < 10 || list.isNull("next")) break
        }
        // Spotify no longer names an artist's most played songs to an app like this one: a search for songs
        // by the artist's name stands in for them, kept to the songs that are in fact this artist's.
        val seen = HashSet<String>()
        for (offset in 0 until 20 step 10) {
            val named = page.name.replace("\"", "")
            val tracks = get(context, "/search?type=track&limit=10&offset=$offset&q=" + enc("artist:\"$named\"")).optJSONObject("tracks")
            val items = tracks?.optJSONArray("items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val row = items.optJSONObject(i)
                    if (!by(row, id)) continue
                    val t = song(row, "")
                    if (t != null && seen.add(t.id)) page.songs.add(t)
                }
            }
            if (items == null || items.length() < 10) break
        }
        return page
    }

    /** The places the account can play on just now: phones, computers and speakers Spotify knows to be awake. */
    @JvmStatic
    @Throws(Exception::class)
    fun devices(context: Context): JSONArray = get(context, "/me/player/devices").optJSONArray("devices") ?: JSONArray()

    /** Moves what is playing to another device, which goes on playing it. Spotify does this for Premium accounts. */
    @JvmStatic
    @Throws(Exception::class)
    fun transfer(context: Context, device: String) {
        send(context, "PUT", "/me/player", JSONObject().put("device_ids", JSONArray().put(device)).put("play", true))
    }

    /** The name desktop Sonora gives the Soloist player it runs on the computer, as Spotify lists it. */
    const val SOLOIST = "Sonora Soloist"

    /** How many songs are sent with one start, so the call stays within the list Spotify takes at once. */
    const val PLAY_LIMIT = 50

    /** Whether a device Spotify lists is the Soloist player of desktop Sonora. */
    @JvmStatic
    fun soloist(device: JSONObject?): Boolean =
        device != null &&
            device.optString("name").trim { it <= ' ' }.lowercase(Locale.ROOT).startsWith(SOLOIST.lowercase(Locale.ROOT))

    /** The Soloist player among these devices, or null: Spotify leaves out a player whose session dropped. */
    @JvmStatic
    fun soloist(devices: JSONArray?): JSONObject? {
        if (devices == null) return null
        for (i in 0 until devices.length()) {
            val device = devices.optJSONObject(i)
            if (device != null && soloist(device) && !device.optString("id").isEmpty()) return device
        }
        return null
    }

    /** A Spotify song's uri as the Web API takes it, or null for a song of another service. */
    @JvmStatic
    fun uri(track: Track?): String? {
        // equals() and not ==: a song whose source is null fails here as it did in Java, rather than counting as another service's.
        if (track == null || !track.source.equals("spotify")) return null
        val id = if (track.id.startsWith("spotify:track:")) track.id.substring(14) else track.id
        return if (id.matches(BARE_ID)) "spotify:track:$id" else null
    }

    /**
     * Starts these songs on a device, the one at `offset` first and `positionMs` into it, in place of what the account
     * played. Unlike transfer it needs nothing playing anywhere, so it can wake a device that sits idle, as long as
     * Spotify lists it. Only the first PLAY_LIMIT songs are sent.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun play(context: Context, device: String, uris: List<String>, offset: Int, positionMs: Long) {
        val songs = JSONArray()
        for (uri in uris) {
            if (songs.length() >= PLAY_LIMIT) break
            songs.put(uri)
        }
        val body = JSONObject()
            .put("uris", songs)
            .put("offset", JSONObject().put("position", max(0, min(offset, songs.length() - 1))))
            .put("position_ms", max(0L, positionMs))
        send(context, "PUT", "/me/player/play?device_id=" + enc(device), body)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun volume(context: Context, device: String, percent: Int) {
        send(context, "PUT", "/me/player/volume?volume_percent=" + max(0, min(100, percent)) + "&device_id=" + enc(device), null)
    }

    /** One read of the Web API. A refused token is renewed once, and a call asked to slow down waits once. */
    @Throws(Exception::class)
    private fun get(context: Context, path: String): JSONObject {
        var refused: String? = null
        var slowed = false
        while (true) {
            val token = token(context, refused)
            val answer = exchange(if (path.startsWith("https://api.spotify.com/")) path else API + path, null, token)
            val code = answer.code
            if (code < 400) return json(answer)
            if (code == 401 && refused == null) {
                refused = token
                continue
            }
            if (code == 429 && !slowed) {
                slowed = true
                var wait = 2L
                try {
                    wait = answer.wait.toLong()
                } catch (e: Exception) {
                }
                if (wait <= 15) {
                    Thread.sleep(max(1L, wait) * 1000)
                    continue
                }
            }
            throw IOException("HTTP $code")
        }
    }

    private fun date(text: String): Long =
        try {
            Instant.parse(text).toEpochMilli()
        } catch (e: Exception) {
            0
        }

    /** A song as the library keeps it, or null for an episode, a file of the user's own or a row Spotify left empty. */
    private fun song(o: JSONObject?, added: String): Track? {
        if (o == null || o.optString("type", "track") != "track" || o.optBoolean("is_local") ||
            !o.optString("uri").startsWith("spotify:track:")
        ) {
            return null
        }
        val artist = StringBuilder()
        val names = o.optJSONArray("artists")
        if (names != null) {
            for (i in 0 until names.length()) {
                val one = names.optJSONObject(i)
                if (one == null || one.optString("name").isEmpty()) continue
                if (artist.length > 0) artist.append(", ")
                artist.append(one.optString("name"))
            }
        }
        val album = o.optJSONObject("album")
        val images = album?.optJSONArray("images")
        val cover = if (images == null || images.length() == 0) "" else images.optJSONObject(0)!!.optString("url")
        val t = Track(
            o.optString("uri"),
            o.optString("name"),
            artist.toString(),
            if (album == null) "" else album.optString("name"),
            "spotify",
            o.optLong("duration_ms"),
            cover
        )
        t.added = date(added)
        return t
    }

    /** A row of a listing holds its song under "item", which older answers called "track". */
    private fun row(row: JSONObject?): Track? {
        if (row == null) return null
        val o = row.optJSONObject("item") ?: row.optJSONObject("track")
        return song(o, row.optString("added_at"))
    }

    @JvmStatic
    @Throws(Exception::class)
    fun liked(context: Context): MutableList<Track> {
        val found = LinkedHashMap<String, Track>()
        for (offset in 0 until 50000 step 50) {
            val page = get(context, "/me/tracks?limit=50&offset=$offset")
            val items = page.optJSONArray("items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val t = row(items.optJSONObject(i))
                    if (t != null) found.putIfAbsent(t.key(), t)
                }
            }
            if (items == null || items.length() < 50 || page.isNull("next")) break
        }
        return ArrayList(found.values)
    }

    /** The user's playlists, in the shape the other services' playlists are kept in. */
    @JvmStatic
    @Throws(Exception::class)
    fun playlists(context: Context): JSONArray {
        val out = JSONArray()
        for (offset in 0 until 5000 step 50) {
            val page = get(context, "/me/playlists?limit=50&offset=$offset")
            val items = page.optJSONArray("items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i)
                    if (o == null || o.optString("id").isEmpty()) continue
                    val images = o.optJSONArray("images")
                    val owner = o.optJSONObject("owner")
                    out.put(
                        JSONObject()
                            .put("id", "spotify:playlist:" + o.optString("id"))
                            .put("title", o.optString("name"))
                            .put("source", "spotify")
                            .put("owner", if (owner == null || owner.isNull("display_name")) "" else owner.optString("display_name"))
                            .put("artwork", if (images == null || images.length() == 0) "" else images.optJSONObject(0)!!.optString("url"))
                    )
                }
            }
            if (items == null || items.length() < 50 || page.isNull("next")) break
        }
        return out
    }

    /**
     * A playlist's songs, in its order and with its repeats. Spotify hands these out only for the user's own
     * playlists; one they merely follow answers with nothing to read, which is an empty list here.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun playlist(context: Context, id: String): MutableList<Track> {
        if (id.startsWith("spotify:album:")) return album(context, id.substring("spotify:album:".length))
        val bare = if (id.startsWith("spotify:playlist:")) id.substring("spotify:playlist:".length) else id
        val found = ArrayList<Track>()
        for (offset in 0 until 20000 step 100) {
            val page = try {
                get(context, "/playlists/" + enc(bare) + "/items?limit=100&offset=$offset")
            } catch (refused: IOException) {
                if (offset == 0 && ("HTTP 403" == refused.message || "HTTP 404" == refused.message)) return found
                throw refused
            }
            val items = page.optJSONArray("items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val t = row(items.optJSONObject(i))
                    if (t != null) found.add(t)
                }
            }
            if (items == null || items.length() < 100 || page.isNull("next")) break
        }
        return found
    }

    /** An album's songs, in its order. Its songs come without the album they are on, which is put back here. */
    @Throws(Exception::class)
    private fun album(context: Context, bare: String): MutableList<Track> {
        val album = get(context, "/albums/" + enc(bare))
        val found = ArrayList<Track>()
        val tracks = album.optJSONObject("tracks")
        val items = tracks?.optJSONArray("items")
        val about = JSONObject().put("name", album.optString("name")).put("images", album.optJSONArray("images"))
        if (items != null) {
            for (i in 0 until items.length()) {
                val o = items.optJSONObject(i) ?: continue
                val t = song(o.put("album", about), "")
                if (t != null) found.add(t)
            }
        }
        return found
    }

    @Throws(Exception::class)
    private fun shelf(title: String?, items: JSONArray): JSONObject = JSONObject().put("title", title).put("items", items)

    @Throws(Exception::class)
    private fun card(t: Track): JSONObject = JSONObject().put("kind", "track").put("track", t.json())

    /**
     * A home page for Spotify, put together from what the Web API tells of the account: its playlists as the
     * shortcuts, what was played lately, the songs played most, and the albums kept. Spotify's own home page, with
     * its mixes made for the account, is not handed to an app. A part Spotify refuses (the account signed in
     * before Sonora asked for it) is left out.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun home(context: Context): JSONObject {
        val sections = JSONArray()
        val quick = JSONArray()
        var refused = 0
        val lists = JSONArray()
        try {
            val all = playlists(context)
            for (i in 0 until all.length()) lists.put(JSONObject(all.getJSONObject(i).toString()).put("kind", "playlist"))
        } catch (e: IOException) {
            refused++
        }
        if (lists.length() > 0) sections.put(shelf("", lists))
        try {
            val items = get(context, "/me/player/recently-played?limit=50").optJSONArray("items")
            val cards = JSONArray()
            val seen = HashSet<String>()
            if (items != null) {
                for (i in 0 until items.length()) {
                    if (cards.length() >= 20) break
                    val t = row(items.optJSONObject(i))
                    if (t != null && seen.add(t.key())) cards.put(card(t))
                }
            }
            if (cards.length() > 0) sections.put(shelf(Languages.string(context, R.string.spotify_home_recent), cards))
        } catch (e: IOException) {
            refused++
        }
        try {
            val items = get(context, "/me/top/tracks?limit=30&time_range=short_term").optJSONArray("items")
            val cards = JSONArray()
            if (items != null) {
                for (i in 0 until items.length()) {
                    val t = song(items.optJSONObject(i), "") ?: continue
                    if (quick.length() < 20) quick.put(t.json())
                    cards.put(card(t))
                }
            }
            if (cards.length() > 0) sections.put(shelf(Languages.string(context, R.string.spotify_home_top), cards))
        } catch (e: IOException) {
            refused++
        }
        try {
            val items = get(context, "/me/albums?limit=20").optJSONArray("items")
            val cards = JSONArray()
            if (items != null) {
                for (i in 0 until items.length()) {
                    val row = items.optJSONObject(i)
                    val o = row?.optJSONObject("album")
                    if (o == null || o.optString("id").isEmpty()) continue
                    val images = o.optJSONArray("images")
                    val artists = o.optJSONArray("artists")
                    val first = artists?.optJSONObject(0)
                    cards.put(
                        JSONObject()
                            .put("kind", "album")
                            .put("id", "spotify:album:" + o.optString("id"))
                            .put("title", o.optString("name"))
                            .put("source", "spotify")
                            .put("owner", if (first == null) "" else first.optString("name"))
                            .put("artwork", if (images == null || images.length() == 0) "" else images.optJSONObject(0)!!.optString("url"))
                    )
                }
            }
            if (cards.length() > 0) sections.put(shelf(Languages.string(context, R.string.spotify_home_albums), cards))
        } catch (e: IOException) {
            refused++
        }
        if (lists.length() > 0) sections.put(shelf(Languages.string(context, R.string.your_playlists), lists))
        if (sections.length() == 0 && refused > 0) throw IOException("home_refused")
        return JSONObject().put("quick_picks", quick).put("sections", sections)
    }

    /** Songs by name; Spotify answers an app of this kind with ten at most. */
    @JvmStatic
    @Throws(Exception::class)
    fun search(context: Context, query: String): MutableList<Track> {
        val found = ArrayList<Track>()
        val tracks = get(context, "/search?type=track&limit=10&q=" + enc(query)).optJSONObject("tracks")
        val items = tracks?.optJSONArray("items")
        if (items != null) {
            for (i in 0 until items.length()) {
                val t = song(items.optJSONObject(i), "")
                if (t != null) found.add(t)
            }
        }
        return found
    }

    @Suppress("DEPRECATION")
    @SuppressLint("PackageManagerGetSignatures")
    @Throws(Exception::class)
    private fun legacySigners(context: Context): Array<Signature>? =
        context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures

    /** The fingerprint of the certificate this copy of the app is signed with, as Spotify's dashboard asks for it. */
    @JvmStatic
    fun fingerprint(context: Context): String =
        try {
            val signers: Array<Signature>? =
                if (Build.VERSION.SDK_INT >= 28) {
                    context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                        .signingInfo!!.apkContentsSigners
                } else {
                    legacySigners(context)
                }
            val out = StringBuilder()
            for (b in MessageDigest.getInstance("SHA-1").digest(signers!![0].toByteArray())) {
                if (out.length > 0) out.append(':')
                out.append(String.format("%02X", b))
            }
            out.toString()
        } catch (e: Exception) {
            ""
        }
}
