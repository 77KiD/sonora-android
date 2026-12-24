package org.sonora.personal

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Making and changing playlists where the service lets its own apps do so: Spotify, YouTube Music, Tidal,
 * Deezer, Apple Music, and the listener's own Jellyfin, Plex or Subsonic server. A change is made on the service
 * first; only when it took is the list of playlists Sonora keeps changed to match, so the two never disagree
 * because a call failed. A playlist someone else made is refused by its service, which is then what is said.
 *
 * Playlists of the phone's own songs belong to no service: Sonora keeps them, each with the songs put in it.
 */
object Playlists {
    @JvmStatic
    fun editable(context: Context, source: String): Boolean {
        if (source == "local") return true
        if (source == "spotify") return SpotifyWeb.ready(context)
        if (source == "youtube") return YouTubeAccount.signedIn(context)
        return MediaServer.`is`(source) && MediaServer.ready(context, source)
    }

    /** The songs of one of the phone's own playlists, in the order they were put in it. */
    @JvmStatic
    fun local(context: Context, id: String?): MutableList<Track> {
        val out = ArrayList<Track>()
        try {
            val a = JSONArray(context.getSharedPreferences("local_library", 0).getString("list:$id", "[]"))
            for (i in 0 until a.length()) out.add(Track.from(a.getJSONObject(i)))
        } catch (ignored: Exception) {
        }
        return out
    }

    private fun localKeep(context: Context, id: String?, tracks: List<Track>) {
        val a = JSONArray()
        for (t in tracks) a.put(t.json())
        context.getSharedPreferences("local_library", 0).edit().putString("list:$id", a.toString()).apply()
    }

    /** A new playlist of the phone's own songs. */
    @JvmStatic
    @Throws(Exception::class)
    fun createLocal(context: Context, name: String, tracks: List<Track>): JSONObject {
        val id = "local-" + System.currentTimeMillis()
        localKeep(context, id, tracks)
        val made = JSONObject().put("id", id).put("title", name).put("source", "local").put("owner", "").put("artwork", "")
        val all = kept(context, "local")
        val next = JSONArray()
        next.put(made)
        for (i in 0 until all.length()) next.put(all.opt(i))
        keep(context, "local", next)
        return made
    }

    private fun kept(context: Context, source: String?): JSONArray =
        try {
            JSONArray(context.getSharedPreferences(source + "_library", 0).getString("playlists", "[]"))
        } catch (e: Exception) {
            JSONArray()
        }

    private fun keep(context: Context, source: String?, lists: JSONArray) {
        context.getSharedPreferences(source + "_library", 0).edit().putString("playlists", lists.toString()).apply()
    }

    /** The playlists of one service, as Sonora last read them. */
    @JvmStatic
    fun of(context: Context, source: String?): MutableList<JSONObject> {
        val out = ArrayList<JSONObject>()
        val all = kept(context, source)
        for (i in 0 until all.length()) {
            val p = all.optJSONObject(i)
            if (p != null && !p.optString("id").isEmpty()) out.add(p)
        }
        return out
    }

    /** A new playlist holding `first`. Plex makes a playlist only around a song, so one is always given. */
    @JvmStatic
    @Throws(Exception::class)
    fun create(context: Context, source: String, name: String, first: Track?): JSONObject {
        val made: JSONObject
        if (source == "local") {
            val tracks = ArrayList<Track>()
            if (first != null) tracks.add(first)
            return createLocal(context, name, tracks)
        }
        if (source == "spotify") {
            made = SpotifyWeb.createPlaylist(context, name)
            if (first != null) SpotifyWeb.playlistAdd(context, made.getString("id"), first.id)
        } else if (source == "youtube") {
            val id = YouTubeAccount.playlistEdit("create", JSONObject().put("title", name)).optString("id")
            if (id.isEmpty()) throw IOException("not_made")
            made = JSONObject().put("id", id).put("title", name).put("source", "youtube").put("owner", "").put("artwork", "")
            if (first != null) YouTubeAccount.playlistEdit("add", JSONObject().put("id", id).put("video", first.id))
        } else {
            made = MediaServer.createPlaylist(context, source, name, first)
        }
        val all = kept(context, source)
        val next = JSONArray()
        next.put(made)
        for (i in 0 until all.length()) next.put(all.opt(i))
        keep(context, source, next)
        return made
    }

    @JvmStatic
    @Throws(Exception::class)
    fun add(context: Context, playlist: JSONObject, track: Track) {
        val source = playlist.optString("source")
        val id = playlist.optString("id")
        if (source == "local") {
            val tracks = local(context, id)
            for (t in tracks) if (t.id == track.id) return
            tracks.add(track)
            localKeep(context, id, tracks)
            return
        }
        if (source == "spotify") {
            SpotifyWeb.playlistAdd(context, id, track.id)
        } else if (source == "youtube") {
            YouTubeAccount.playlistEdit("add", JSONObject().put("id", id).put("video", track.id))
        } else {
            MediaServer.playlistAdd(context, source, id, track)
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun remove(context: Context, playlist: JSONObject, track: Track) {
        val source = playlist.optString("source")
        val id = playlist.optString("id")
        if (source == "local") {
            val tracks = local(context, id)
            tracks.removeIf { it.id == track.id }
            localKeep(context, id, tracks)
            return
        }
        if (source == "spotify") {
            SpotifyWeb.playlistRemove(context, id, track.id)
        } else if (source == "youtube") {
            YouTubeAccount.playlistEdit("remove", JSONObject().put("id", id).put("video", track.id))
        } else {
            MediaServer.playlistRemove(context, source, id, track)
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun rename(context: Context, playlist: JSONObject, name: String) {
        val source = playlist.optString("source")
        val id = playlist.optString("id")
        if (source == "local") {
            // Nothing to tell a service: only the kept list below changes.
        } else if (source == "spotify") {
            SpotifyWeb.playlistRename(context, id, name)
        } else if (source == "youtube") {
            YouTubeAccount.playlistEdit("rename", JSONObject().put("id", id).put("title", name))
        } else {
            MediaServer.playlistRename(context, source, id, name)
        }
        val all = kept(context, source)
        for (i in 0 until all.length()) {
            val p = all.optJSONObject(i)
            if (p != null && p.optString("id") == id) p.put("title", name)
        }
        keep(context, source, all)
    }

    /** Deletes a playlist. On Spotify that is taking it out of the account's library, which is all Spotify offers. */
    @JvmStatic
    @Throws(Exception::class)
    fun delete(context: Context, playlist: JSONObject) {
        val source = playlist.optString("source")
        val id = playlist.optString("id")
        if (source == "local") {
            context.getSharedPreferences("local_library", 0).edit().remove("list:$id").apply()
        } else if (source == "spotify") {
            SpotifyWeb.playlistDelete(context, id)
        } else if (source == "youtube") {
            YouTubeAccount.playlistEdit("delete", JSONObject().put("id", id))
        } else {
            MediaServer.playlistDelete(context, source, id)
        }
        val all = kept(context, source)
        val next = JSONArray()
        for (i in 0 until all.length()) {
            val p = all.optJSONObject(i)
            if (p != null && p.optString("id") != id) next.put(p)
        }
        keep(context, source, next)
    }
}
