package org.sonora.personal

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64
import java.util.function.BooleanSupplier

/** Android storage/lifecycle adapter; all account and library calls run in upstream ytmusic-rs. */
class YouTubeAccount(context: Context) {
    private val context: Context = context.applicationContext
    private val store = SecureStore(context, "youtube_account")

    @Volatile
    private var session = 0L

    @Volatile
    private var profileName = "YouTube Music"

    @JvmField
    @Volatile
    var ready = false

    @Throws(Exception::class)
    fun restore() {
        val saved = store.read() ?: return
        val data = JSONObject(saved)
        keyed(data)
        publish(open(data, false))
    }

    /**
     * Gives `data` the key under which the native side keeps the cookies Google rotates to. The key lives with the
     * sign-in itself, which the phone's Keystore encrypts, so the cookie file is worth nothing without the Keystore.
     * An account signed in to before there were keys gets one here, and it is kept before it is used: a file must
     * never be encrypted under a key that was then lost. Where it cannot be kept, the file stays as it was this once.
     * One at a time, as the car's service and the screen may both restore the account.
     */
    @Throws(Exception::class)
    private fun keyed(data: JSONObject) {
        synchronized(KEYING) {
            val saved = store.read() ?: return
            val kept = JSONObject(saved)
            var key = kept.optString(COOKIE_KEY, "")
            if (key.isEmpty()) {
                key = newKey()
                try {
                    store.save(kept.put(COOKIE_KEY, key).toString())
                } catch (unsaved: Exception) {
                    data.remove(COOKIE_KEY)
                    return
                }
            }
            data.put(COOKIE_KEY, key)
        }
    }

    @Throws(Exception::class)
    fun accept(cookies: String?, index: Int, page: String?, active: BooleanSupplier) {
        // A new sign-in has a new key: nothing an earlier one left on the phone opens with it.
        val data = JSONObject().put("cookies", cookies).put("authuser", index).put("page_id", page).put(COOKIE_KEY, newKey())
        val result = open(data, true)
        if (!active.asBoolean) {
            close(result.optLong("session"))
            throw IOException("Cancelled")
        }
        store.save(data.toString())
        kept = true
        publish(result)
    }

    @Throws(Exception::class)
    private fun open(data: JSONObject, fresh: Boolean): JSONObject {
        data.put("fresh", fresh).put("directory", File(context.noBackupFilesDir, "youtube").absolutePath)
        return NativeBridge.INSTANCE.call("yt_open", data)
    }

    private fun publish(result: JSONObject) {
        val old = session
        session = result.optLong("session")
        live = session
        profileName = result.optString("name", "YouTube Music")
        ready = session != 0L
        if (old != 0L && old != session) close(old)
    }

    private fun close(id: Long) {
        if (id != 0L) {
            try {
                NativeBridge.INSTANCE.call("yt_close", JSONObject().put("session", id))
            } catch (ignored: Exception) {
            }
        }
    }

    fun logout() {
        ready = false
        live = 0
        close(session)
        session = 0
        store.clear()
        kept = false
    }

    fun name(): String = profileName

    @Throws(Exception::class)
    private fun request(command: String, data: JSONObject): JSONObject {
        if (!ready) throw IOException("Not signed in")
        return NativeBridge.INSTANCE.call(command, data.put("session", session))
    }

    @Throws(Exception::class)
    fun liked(): MutableList<Track> = tracks(request("yt_liked", JSONObject()).getJSONArray("tracks"))

    /** YouTube Music's own home page: its shelves, the account's when signed in. */
    @Throws(Exception::class)
    fun home(): JSONObject {
        val data = JSONObject()
        if (ready) data.put("session", session)
        return NativeBridge.INSTANCE.call("yt_home", data)
    }

    @Throws(Exception::class)
    fun playlist(id: String?): MutableList<Track> = tracks(request("yt_playlist", JSONObject().put("id", id)).getJSONArray("tracks"))

    @Throws(Exception::class)
    fun playlists(): JSONArray {
        val response = request("yt_playlists", JSONObject())
        val lists = response.getJSONArray("playlists")
        SyncDiagnostics.record(context, "youtube", "playlists_layout", response.optString("shape", "unknown"), lists.length(), "shape")
        return lists
    }

    @Throws(Exception::class)
    fun identities(): JSONArray = request("yt_identities", JSONObject()).getJSONArray("accounts")

    @Throws(Exception::class)
    fun selectPage(page: String?) {
        // With nothing kept there is no account to move: the Java failed on the missing text in the same way.
        val data = JSONObject(store.read()!!)
        keyed(data)
        val current = data.optString("page_id", "")
        data.put("page_id", page).put("copy_from_page", current)
        val result = open(data, false)
        data.remove("copy_from_page")
        data.remove("fresh")
        data.remove("directory")
        store.save(data.toString())
        kept = true
        publish(result)
    }

    @Throws(Exception::class)
    fun search(query: String?): MutableList<Track> {
        val data = JSONObject().put("query", query)
        if (ready) data.put("session", session)
        return tracks(NativeBridge.INSTANCE.call("yt_search", data).getJSONArray("tracks"))
    }

    /** The artists the account follows on YouTube Music: each with its channel, name, picture and a line about it. */
    @Throws(Exception::class)
    fun subscriptions(): JSONArray = request("yt_subscriptions", JSONObject()).getJSONArray("artists")

    @Throws(Exception::class)
    private fun asked(command: String, data: JSONObject): JSONObject {
        if (ready) data.put("session", session)
        return NativeBridge.INSTANCE.call(command, data)
    }

    /** An artist's page: best known songs and albums. */
    @Throws(Exception::class)
    fun artist(id: String?): JSONObject = asked("yt_artist", JSONObject().put("id", id))

    /** The releases of these artists that came out on `since` (YYYY-MM-DD) or later, newest first for each. */
    @Throws(Exception::class)
    fun releases(ids: JSONArray?, since: String?): JSONObject =
        asked("yt_releases", JSONObject().put("ids", ids).put("since", since))

    /** The moods and genres YouTube Music lists, and the shelves of playlists under one of them. */
    @Throws(Exception::class)
    fun genres(): JSONObject = asked("yt_genres", JSONObject())

    @Throws(Exception::class)
    fun genre(id: String?, params: String?): JSONObject = asked("yt_genre", JSONObject().put("id", id).put("params", params))

    companion object {
        /** The name, in what is kept of the account, of the key its cookie file is encrypted under. */
        const val COOKIE_KEY = "cookie_key"
        private val KEYING = Any()

        /** The signed-in session, for the player's station, so it follows the account's taste; 0 when signed out. */
        @JvmField
        @Volatile
        var live = 0L

        @Volatile
        private var kept: Boolean? = null

        /** A key for an account's cookie file: 32 random bytes, in base64. */
        @JvmStatic
        fun newKey(): String {
            val key = ByteArray(32)
            SecureRandom().nextBytes(key)
            return Base64.getEncoder().encodeToString(key)
        }

        /** Whether an account is kept on this phone, which holds before its session is opened too. */
        @JvmStatic
        fun signedIn(context: Context): Boolean {
            if (live != 0L) return true
            kept?.let { return it }
            // Reading the store decrypts it, which is slow: the answer is kept until an account is taken or let go.
            val found = try {
                SecureStore(context, "youtube_account").read() != null
            } catch (unreadable: Exception) {
                false
            }
            kept = found
            return found
        }

        /** Likes a song on YouTube Music, or takes the like away. Before the account's session is open there is no one to tell yet. */
        @JvmStatic
        @Throws(Exception::class)
        fun rate(id: String?, liked: Boolean) {
            val session = live
            if (session == 0L) throw IOException("unreachable")
            NativeBridge.INSTANCE.call("yt_rate", JSONObject().put("session", session).put("id", id).put("liked", liked))
        }

        /** A change to one of the account's own playlists: "create", "rename", "delete", "add" or "remove". */
        @JvmStatic
        @Throws(Exception::class)
        fun playlistEdit(what: String?, data: JSONObject): JSONObject {
            val session = live
            if (session == 0L) throw IOException("unreachable")
            return NativeBridge.INSTANCE.call("yt_playlist_edit", data.put("session", session).put("what", what))
        }

        @JvmStatic
        fun cookie(header: String, key: String?): String {
            for (part in header.split(";")) {
                // Java's trim, which cuts everything up to the space character and nothing else.
                val pair = part.trim { it <= ' ' }.split("=", limit = 2)
                if (pair.size == 2 && pair[0] == key) return pair[1]
            }
            return ""
        }

        /** What people wrote under a video, a page at a time, read as a guest. Nothing is ever written. */
        @JvmStatic
        @Throws(Exception::class)
        fun comments(id: String?, from: String?): JSONObject {
            val data = JSONObject().put("id", id)
            if (from != null) data.put("continuation", from)
            return NativeBridge.INSTANCE.call("yt_comments", data)
        }

        /** A missing array fails as it did in the Java, whose callers catch that. */
        @JvmStatic
        @Throws(Exception::class)
        fun tracks(array: JSONArray?): MutableList<Track> {
            val tracks = ArrayList<Track>()
            for (i in 0 until array!!.length()) tracks.add(Track.from(array.getJSONObject(i)))
            return tracks
        }
    }
}
