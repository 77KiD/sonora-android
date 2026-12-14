// Track is still a package-private Java class in this pass, and a public Kotlin function may not name one. The
// functions here stay public all the same, as Java callers need them; this goes once Track is Kotlin.
@file:Suppress("EXPOSED_PARAMETER_TYPE", "EXPOSED_FUNCTION_RETURN_TYPE")

package org.sonora.personal

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.Collections
import kotlin.math.min

/**
 * The Sonora on the listener's computer, reached over the local network. It is spoken to in the one-line commands
 * its own command line sends, each on a connection of its own. The code `sonora link` printed there is never sent:
 * each connection opens with the two proving to one another that they hold it, and is sealed from then on, see
 * [LinkChannel].
 */
object DesktopLink {
    const val PORT = 47855

    /** The protocol of the desktop's command line; a Sonora that speaks another refuses the line. */
    private const val VERSION = 2
    private const val ASK = "sonora-link?"
    private const val ANSWER = "sonora-link "

    @Volatile
    private var code: String? = null

    @Volatile
    private var read = false

    @JvmStatic
    fun host(context: Context): String = context.getSharedPreferences("desktop", 0).getString("host", "") ?: ""

    @JvmStatic
    fun name(context: Context): String = context.getSharedPreferences("desktop", 0).getString("name", "") ?: ""

    @JvmStatic
    fun paired(context: Context): Boolean = !host(context).isEmpty() && code(context) != null

    // Static like keep and forget, so that the three wait for one another on the one lock, the class's.
    @JvmStatic
    @Synchronized
    private fun code(context: Context): String? {
        if (!read) {
            read = true
            code = try {
                SecureStore(context, "desktop_link").read()
            } catch (e: Exception) {
                null
            }
        }
        return code
    }

    @JvmStatic
    @Synchronized
    @Throws(Exception::class)
    fun keep(context: Context, host: String, name: String, code: String) {
        SecureStore(context, "desktop_link").save(code)
        this.code = code
        read = true
        context.getSharedPreferences("desktop", 0).edit().putString("host", host).putString("name", name).apply()
    }

    @JvmStatic
    @Synchronized
    fun forget(context: Context) {
        SecureStore(context, "desktop_link").clear()
        code = null
        read = true
        context.getSharedPreferences("desktop", 0).edit().clear().apply()
    }

    /** The Sonoras that answer on this network, address to computer name. Only the name is sent back, never a code. */
    @JvmStatic
    fun find(): MutableMap<String, String> {
        val found = LinkedHashMap<String, String>()
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 400
                val ask = ASK.toByteArray(StandardCharsets.UTF_8)
                // Every network the phone is on is asked, its own hotspot too: the plain broadcast address only
                // goes out the default route, which is mobile data when the computer is on the phone's hotspot.
                val all = LinkedHashSet<InetAddress>()
                all.add(InetAddress.getByName("255.255.255.255"))
                try {
                    for (each in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                        if (!each.isUp || each.isLoopback) continue
                        for (address in each.interfaceAddresses) {
                            if (address.broadcast != null) all.add(address.broadcast)
                        }
                    }
                } catch (ignored: Exception) {
                }
                for (to in all) {
                    try {
                        socket.send(DatagramPacket(ask, ask.size, to, PORT))
                    } catch (ignored: Exception) {
                    }
                }
                val until = System.currentTimeMillis() + 1600
                val box = ByteArray(256)
                while (System.currentTimeMillis() < until) {
                    val answer = DatagramPacket(box, box.size)
                    try {
                        socket.receive(answer)
                    } catch (quiet: SocketTimeoutException) {
                        continue
                    }
                    val text = String(answer.data, 0, answer.length, StandardCharsets.UTF_8)
                    if (text.startsWith(ANSWER)) {
                        // The address is put in as it is given, as the Java did: no sender's address comes without one.
                        @Suppress("NULLABILITY_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
                        found.put(answer.address.hostAddress, text.substring(ANSWER.length).trim { it <= ' ' })
                    }
                }
            }
        } catch (ignored: Exception) {
        }
        return found
    }

    /**
     * Why the computer did not do as asked: `refused` (wrong code), `locked` (too many wrong codes), `unreachable`,
     * or the desktop's own word for it.
     */
    class Refused(@JvmField val why: String) : IOException(why)

    /** Sends one command and gives what it answered: null when it only did it, else the value it reported. */
    @JvmStatic
    @Throws(IOException::class)
    fun ask(host: String?, code: String?, body: Any?): JSONObject? {
        try {
            Socket().use { socket ->
                LinkChannel.open(socket, host, code, 20000).use { channel ->
                    channel.send(JSONObject().put("v", VERSION).put("body", body).toString())
                    val line = channel.receive() ?: throw Refused("unreachable")
                    if (!line.startsWith("{")) throw Refused(line.trim { it <= ' ' })
                    val answer = JSONObject(line).get("body")
                    if (answer is JSONObject) {
                        if (answer.has("failed")) {
                            val why = answer.get("failed")
                            throw Refused(if (why is JSONObject) why.keys().next() else java.lang.String.valueOf(why))
                        }
                        return answer.optJSONObject("value")
                    }
                    return null
                }
            }
        } catch (e: Refused) {
            throw e
        } catch (e: JSONException) {
            throw Refused("malformed")
        } catch (e: IOException) {
            throw Refused("unreachable")
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun ask(context: Context, body: Any?): JSONObject? {
        val code = code(context)
        val host = host(context)
        if (code == null || host.isEmpty()) throw Refused("unpaired")
        return ask(host, code, body)
    }

    @Throws(IOException::class)
    private fun of(key: String, value: Any?): JSONObject =
        try {
            JSONObject().put(key, value)
        } catch (e: JSONException) {
            throw IOException(e)
        }

    /** Whether the computer is a Sonora that only knows the plain word to wait with. */
    @Volatile
    private var plainWait = false

    /**
     * Whether the computer is connected and says so itself when what it plays changes, so it need not be asked
     * over and over.
     */
    @Volatile
    private var tells = false

    @JvmStatic
    fun tells(): Boolean = tells

    /**
     * Stays connected and runs `pushed` each time the computer asks this phone to go on with its song, until
     * `open` is closed from another thread. `reached` runs once each time the computer is reached, and `liked`
     * each time its liked songs change, `played` each time what it plays does. A lost connection is made again after a while.
     */
    @JvmStatic
    fun await(
        context: Context,
        open: Array<Socket?>,
        pushed: Runnable,
        reached: Runnable,
        liked: Runnable,
        played: Runnable,
    ) {
        // Asked anew each time the window comes to the front: the computer may have been brought up to date since.
        plainWait = false
        while (open[0] != null) {
            var told = false
            var again = false
            val code = code(context)
            val host = host(context)
            if (code == null || host.isEmpty()) return
            try {
                Socket().use { socket ->
                    synchronized(open) {
                        if (open[0] == null) return
                        open[0] = socket
                    }
                    val channel = LinkChannel.open(socket, host, code, 30000)
                    channel.send(if (plainWait) "wait" else "wait favorites playing")
                    while (true) {
                        val line = channel.receive() ?: break
                        when (line) {
                            "push" -> pushed.run()
                            "favorites" -> liked.run()
                            "playing" -> played.run()
                            "ping" -> {}
                            // A Sonora from before it told of favorites answers the longer word as a command it cannot read.
                            else -> {
                                if (plainWait || told || !line.startsWith("{")) return
                                plainWait = true
                                again = true
                                break
                            }
                        }
                        if (!told) {
                            told = true
                            tells = !plainWait
                            reached.run()
                        }
                    }
                }
            } catch (no: Refused) {
                // A computer that holds another code, takes none for now or is a Sonora from before the sealed
                // connection is not asked over and over: each try would count there as a wrong code.
                if (no.why != "unreachable") {
                    tells = false
                    return
                }
            } catch (lost: IOException) {
            }
            tells = false
            if (again) continue
            if (open[0] == null) return
            try {
                Thread.sleep(5000)
            } catch (stopped: InterruptedException) {
                return
            }
        }
    }

    /** What the computer plays, or null when it plays nothing. */
    @JvmStatic
    @Throws(IOException::class)
    fun current(context: Context): JSONObject? {
        val value = ask(context, of("playback", "current-track"))
        return value?.optJSONObject("current")
    }

    /** `toggle`, `next`, `previous`, `play` or `pause`. */
    @JvmStatic
    @Throws(IOException::class)
    fun playback(context: Context, command: String?) {
        ask(context, of("playback", command))
    }

    /** Switches shuffle on the computer. */
    @JvmStatic
    @Throws(IOException::class)
    fun shuffle(context: Context) {
        ask(context, of("playback", of("shuffle", "toggle")))
    }

    /** Sets repeat on the computer: `off`, `all` or `one`. */
    @JvmStatic
    @Throws(IOException::class)
    fun repeat(context: Context, mode: String?) {
        ask(context, of("playback", of("repeat", mode)))
    }

    @JvmStatic
    @Throws(IOException::class)
    fun seek(context: Context, seconds: Long) {
        ask(context, of("playback", of("seek-time", of("to", seconds))))
    }

    @JvmStatic
    @Throws(IOException::class)
    fun like(context: Context) {
        ask(context, of("like", "toggle"))
    }

    /** The service the computer is on, as the phone names its sources; empty when it has none. */
    @JvmStatic
    @Throws(IOException::class)
    fun provider(context: Context): String {
        val value = ask(context, of("provider", of("current", JSONObject.NULL)))
        return if (value == null) "" else value.optString("provider")
    }

    /**
     * Puts the computer on `service` when it is on another, and waits until it is: a song is only played by the
     * service it is from. Refused when the computer has no account there.
     */
    @JvmStatic
    @Throws(IOException::class)
    fun onService(context: Context, service: String) {
        if (service == provider(context)) return
        ask(context, of("provider", of("current", service)))
        try {
            var i = 0
            while (i < 20 && service != provider(context)) {
                Thread.sleep(500)
                i++
            }
            // its player and what it knows of the account's other devices come up a moment after the switch
            Thread.sleep(3000)
        } catch (e: InterruptedException) {
            throw IOException(e)
        }
    }

    /**
     * Has the computer play a song from a link, from `seconds` into it. True when it took the song over as one
     * playing elsewhere on the account, which brings that player's queue with it.
     */
    @JvmStatic
    @Throws(IOException::class)
    fun play(context: Context, link: String?, seconds: Long): Boolean {
        // A Spotify song this phone just played is one the computer follows as playing elsewhere: it takes that
        // over itself, place and queue included. Asked for by link instead, it would steer the phone.
        var taken = false
        try {
            ask(context, of("playback", "here"))
            taken = true
        } catch (notElsewhere: Refused) {
            if (notElsewhere.why == "unreachable" || notElsewhere.why == "refused" || notElsewhere.why == "locked") {
                throw notElsewhere
            }
        }
        // It starts the song itself, also one this phone had already stopped.
        if (taken) return true
        ask(context, of("queue", of("play", JSONArray().put(of("link", link)))))
        if (seconds > 3) seek(context, seconds)
        // A song the computer already holds paused is not started by being asked for again.
        playback(context, "play")
        return false
    }

    /** How many songs of a queue go across with a song; the computer shows no more of its own either. */
    const val QUEUE_LIMIT = 100

    /**
     * What the computer has lined up around its song, as songs of the phone's own from `provider`: those played
     * before it are put in `before`, those to come are returned. A song the phone could not play is left out.
     */
    @JvmStatic
    @Throws(IOException::class)
    fun queued(context: Context, provider: String, before: MutableList<Track>): MutableList<Track> {
        val after = ArrayList<Track>()
        val value = ask(context, of("queue", "snapshot"))
        val queue = value?.optJSONObject("queue") ?: return after
        songs(queue.optJSONArray("previous"), provider, before)
        songs(queue.optJSONArray("upcoming"), provider, after)
        return after
    }

    private fun songs(entries: JSONArray?, provider: String, into: MutableList<Track>) {
        if (entries == null) return
        for (i in 0 until entries.length()) {
            val entry = entries.optJSONObject(i)
            val song = if (entry == null) null else song(entry.optJSONObject("track"), provider)
            if (song != null) into.add(song)
        }
    }

    /**
     * The songs the computer has only suggested after its queue, in its order, as songs of the phone's own from
     * `provider`: each one's key and the `uid` of its row there. The computer keeps these when its queue is cleared
     * and plays them after whatever it is sent, so sent to it as queued songs as well they would play there twice.
     */
    @JvmStatic
    @Throws(IOException::class)
    fun suggestions(context: Context, provider: String): MutableList<Array<String>> {
        val rows = ArrayList<Array<String>>()
        val value = ask(context, of("queue", "snapshot"))
        val queue = value?.optJSONObject("queue")
        val entries = queue?.optJSONArray("upcoming") ?: return rows
        for (i in 0 until entries.length()) {
            val entry = entries.optJSONObject(i)
            if (entry == null || entry.optString("kind") != "suggested") continue
            val song = song(entry.optJSONObject("track"), provider)
            val uid = entry.optString("uid")
            if (song != null && !uid.isEmpty()) rows.add(arrayOf(song.key(), uid))
        }
        return rows
    }

    /** Takes the row `uid` out of what the computer has lined up. A row it no longer holds is no trouble. */
    @JvmStatic
    @Throws(IOException::class)
    fun unline(context: Context, uid: String?) {
        try {
            ask(context, of("queue", of("remove", of("uid", uid))))
        } catch (e: Refused) {
            if (e.why == "unreachable" || e.why == "refused" || e.why == "locked") throw e
        }
    }

    /**
     * Has the computer line these songs up after the one it plays, in place of what it had there. The computer
     * takes a group of links whole or not at all, so they go a few at a time: one it cannot read costs its group
     * and not the queue. With no songs its queue is only cleared: the songs it suggests itself stay. Returns how
     * many it took.
     */
    @JvmStatic
    @Throws(IOException::class)
    fun line(context: Context, links: List<String?>): Int {
        ask(context, of("queue", "clear-upcoming"))
        var taken = 0
        var from = 0
        while (from < links.size) {
            val items = JSONArray()
            val to = min(links.size, from + 20)
            for (i in from until to) items.put(of("link", links[i]))
            try {
                ask(context, of("queue", of("add", items)))
                taken += to - from
            } catch (e: Refused) {
                if (e.why == "unreachable" || e.why == "refused" || e.why == "locked") throw e
                Log.w("Sonora", "desktop queue: ${to - from} songs not taken (${e.why})")
            }
            from += 20
        }
        return taken
    }

    /**
     * The computer's liked songs (`favorites`) or what played there lately (`history`), as songs of this phone's
     * own. Empty when its current service is one the phone does not share with it. `source[0]` is set to that
     * service, or to null.
     */
    @JvmStatic
    @Throws(IOException::class)
    fun listed(context: Context, which: String?, source: Array<String?>): MutableList<Track> {
        val tracks = ArrayList<Track>()
        source[0] = null
        val value = ask(context, of("phone", which))
        val listed = value?.optJSONObject("tracks") ?: return tracks
        val provider = listed.optString("provider")
        val songs = listed.optJSONArray("tracks")
        if (provider != "spotify" && provider != "youtube") return tracks
        source[0] = provider
        if (songs == null) return tracks
        for (i in 0 until songs.length()) {
            val song = songs.optJSONObject(i)
            if (song == null || song.isNull("id")) continue
            val id = song.optString("id")
            if (id.isEmpty()) continue
            tracks.add(
                Track(
                    if (provider == "spotify") "spotify:track:$id" else id,
                    song.optString("title"),
                    artists(song),
                    song.optString("album"),
                    provider,
                    song.optLong("duration") * 1000,
                    if (song.isNull("cover")) "" else song.optString("cover"),
                ),
            )
        }
        return tracks
    }

    /** Has the computer like a song by its link, on the service it is signed in to. */
    @JvmStatic
    @Throws(IOException::class)
    fun likeThere(context: Context, link: String?) {
        ask(context, of("phone", of("like", link)))
    }

    /**
     * Tells the computer a song became a favorite here or stopped being one. The computer likes it on its service
     * when that is the song's own, and otherwise only keeps it in its list of favorites. A Sonora from before that
     * list is asked the one thing it knows, to like the song.
     */
    @JvmStatic
    @Throws(IOException::class)
    fun favoriteThere(context: Context, track: Track, link: String?, on: Boolean) {
        try {
            val said = JSONObject().put("provider", track.source).put("link", link)
            if (on) {
                val artists = JSONArray()
                for (name in track.artist.split(", ")) {
                    if (!name.isEmpty()) artists.put(name)
                }
                val id = if (track.id.startsWith("spotify:track:")) track.id.substring(14) else track.id
                said.put(
                    "track",
                    JSONObject().put("id", id).put("title", track.title).put("artists", artists)
                        .put("album", track.album)
                        .put("cover", if (track.artwork.isEmpty()) JSONObject.NULL else track.artwork)
                        .put("duration", track.duration / 1000),
                )
            }
            try {
                ask(context, of("phone", of(if (on) "favorite" else "unfavorite", said)))
            } catch (e: Refused) {
                if (e.why != "malformed") throw e
                if (on) likeThere(context, link)
            }
        } catch (e: JSONException) {
            throw IOException(e)
        }
    }

    /** The link the desktop knows a song of the phone's by, or null when it cannot play it from one. */
    @JvmStatic
    fun link(track: Track): String? {
        if (track.source == "spotify") {
            return if (track.id.startsWith("spotify:")) track.id else "spotify:track:" + track.id
        }
        if (track.source == "youtube") return "https://music.youtube.com/watch?v=" + track.id
        return null
    }

    /**
     * The song the computer plays as one of the phone's own, or null when it comes from a service the phone
     * does not share with it.
     */
    @JvmStatic
    fun track(current: JSONObject): Track? = song(current.optJSONObject("track"), current.optString("provider"))

    /** One of the computer's songs as the phone's own, when its id is one the phone's service would know. */
    private fun song(song: JSONObject?, provider: String): Track? {
        if (song == null || song.isNull("id")) return null
        val id = song.optString("id")
        val artists = artists(song)
        val source = when (provider) {
            "spotify" -> "spotify"
            "youtube" -> "youtube"
            else -> null
        }
        if (source == null ||
            !Regex(if (source == "spotify") "[A-Za-z0-9]{22}" else "[A-Za-z0-9_-]{11}").matches(id)
        ) {
            return null
        }
        return Track(
            if (source == "spotify") "spotify:track:$id" else id,
            song.optString("title"),
            artists,
            song.optString("album"),
            source,
            song.optLong("duration") * 1000,
            if (song.isNull("cover")) "" else song.optString("cover"),
        )
    }

    /** The same song as something to show, whichever service it is from. */
    @JvmStatic
    fun shown(current: JSONObject): Track? {
        val song = current.optJSONObject("track") ?: return null
        return Track(
            "desktop:" + song.optString("id", song.optString("title")),
            song.optString("title"),
            artists(song),
            song.optString("album"),
            "desktop",
            song.optLong("duration") * 1000,
            if (song.isNull("cover")) "" else song.optString("cover"),
        )
    }

    /** The names under a song's `artists`, with a comma between them; the Java wrote this loop out in each place. */
    private fun artists(song: JSONObject): String {
        val artists = StringBuilder()
        val names = song.optJSONArray("artists")
        if (names != null) {
            for (i in 0 until names.length()) {
                if (i > 0) artists.append(", ")
                artists.append(names.optString(i))
            }
        }
        return artists.toString()
    }
}
