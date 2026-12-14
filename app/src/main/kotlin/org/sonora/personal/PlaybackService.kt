// Track is still a package-private Java class while the classes are moved to Kotlin one at a time, and Kotlin
// will not show such a type in a public signature. Once Track is Kotlin this line has nothing left to do.
@file:Suppress("EXPOSED_PARAMETER_TYPE", "EXPOSED_PROPERTY_TYPE", "EXPOSED_FUNCTION_RETURN_TYPE")

package org.sonora.personal

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Resources
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.ArrayDeque
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One queue and media session; visible YouTube playback is delegated to the foreground screen. */
class PlaybackService : Service() {
    /**
     * A downloaded language's words over the app's own; see Languages. Nullable because [getResources] may be
     * asked before this is set, while the class above this one is still being made.
     */
    private val words: Languages.Holder? = Languages.Holder()

    override fun getResources(): Resources {
        val base = super.getResources()
        return if (words == null) base else words.get(this, base)
    }

    interface VideoHost {
        fun video(action: String, track: Track?, generation: Int, position: Long)
    }

    /** The YouTube player page; the service owns it, so YouTube songs play with no Sonora window open. */
    private var player: YouTubePlayer? = null

    /**
     * The YouTube page's process was killed, by the system for memory or with Sonora's task swiped away; it is often
     * noticed only when Sonora next asks the page to play. A song meant to play starts again on a new page from
     * where it was, and a paused one waits there to be resumed.
     */
    private var goneAt = 0L

    private fun video(action: String) {
        player?.video(action, current, generation, position)
    }

    private fun video(action: String, fade: Long) {
        player?.video(action, current, generation, fade)
    }

    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayList<Track>()
    private var media: MediaPlayer? = null

    /** A whole Apple Music song and a Tidal song at its best play through this, in place of `media`. */
    private var streamed: StreamPlayer? = null

    /** The play a broken segment stream was last started anew for, so it is done once a song. */
    private var retried = -1
    private lateinit var session: MediaSession
    private lateinit var audio: AudioManager
    private lateinit var focus: AudioFocusRequest
    private lateinit var wake: PowerManager.WakeLock
    private var index = 0
    private var generation = 0
    private var resumeOnFocus = false
    private var foreground = false
    private var statusPending = false
    private var queuePending = false
    private var upcoming = -1
    private var queuedNext = -1
    private var unplayable = 0

    /** Songs played before this one, latest first, so previous goes back the way playback came, shuffled or not. */
    private val back = ArrayDeque<Int>()

    /** Where the next song played starts: a song taken up again where it was left. */
    private var startAt = 0L
    private var savedAt = 0L
    private var seekOnStart = 0L

    /** Songs already played since the queue was picked, and those of them played in this pass of a shuffle. */
    private val heard = HashSet<String>()
    private val shuffled = HashSet<String>()

    private fun remember() {
        back.push(index)
        while (back.size > 200) back.removeLast()
        if (index >= 0 && index < queue.size) {
            val key = queue[index].key()
            heard.add(key)
            shuffled.add(key)
        }
    }

    private fun drop(gone: Set<String>) {
        val sounds = current
        val mine = sounds != null && sounds.source == "local" && gone.contains(sounds.id)
        radioStaged.removeIf { it.source == "local" && gone.contains(it.id) }
        source.removeIf { it.source == "local" && gone.contains(it.id) }
        val removed = ArrayList<Int>()
        for (i in queue.size - 1 downTo 0) {
            val t = queue[i]
            if (t.source == "local" && gone.contains(t.id) && !(mine && i == index)) {
                queue.removeAt(i)
                removed.add(i)
            }
        }
        if (!removed.isEmpty()) moved(removed)
        if (mine) {
            if (queue.size <= 1) {
                stopSelf()
                return
            }
            val sounding = playing || loading
            val at = index
            queue.removeAt(at)
            moved(listOf(at))
            index = if (at >= queue.size) 0 else at
            if (sounding) {
                playCurrent()
            } else {
                generation++
                dropAhead()
                releaseMedia()
                val now = queue[index]
                current = now
                position = 0
                duration = now.duration
                updateMetadata()
            }
        }
        if (mine || !removed.isEmpty()) publish(0)
    }

    /** Songs at these places left the queue: the places Sonora keeps move up with what is left. */
    private fun moved(removed: List<Int>) {
        var before = 0
        for (r in removed) if (r < index) before++
        index = max(0, index - before)
        val kept = ArrayDeque<Int>()
        for (b in back) {
            if (removed.contains(b)) continue
            var less = 0
            for (r in removed) if (r < b) less++
            kept.addLast(b - less)
        }
        back.clear()
        back.addAll(kept)
        upcoming = -1
        if (queuedNext >= 0) queuedNext = -2
        dropAhead()
    }

    /**
     * The songs the user picked, in the order they were picked in: what a shuffle mixes and what turning it off
     * goes back to, as on the computer. The similar songs Sonora adds are not among them.
     */
    private val source = ArrayList<Track>()

    /**
     * Lays the queue out anew for the shuffle as it now stands, as the computer does. What was played stays above
     * the song playing. Shuffled, every other song picked follows in a new order; unshuffled, the songs after this
     * one in the order they were picked in. The similar songs not played yet stay last. A queue just picked
     * (`fresh`) has no history: shuffled, it opens with the song picked and mixes all the others.
     */
    private fun reorder(fresh: Boolean) {
        if (source.isEmpty() || queue.isEmpty() || index < 0 || index >= queue.size) return
        val now = queue[index]
        val past = ArrayList<Track>()
        if (!fresh) {
            if (back.isEmpty()) {
                past.addAll(queue.subList(0, index))
            } else {
                for (at in back) if (at >= 0 && at < queue.size && at != index) past.add(0, queue[at])
            }
        }
        val suggested = ArrayList<Track>()
        for (i in index + 1 until queue.size) {
            val t = queue[i]
            if (radioAdded.contains(t.key()) && !heard.contains(t.key())) suggested.add(t)
        }
        val next = ArrayList<Track>()
        if (shuffle) {
            for (t in source) if (t.key() != now.key()) next.add(t)
            next.shuffle()
        } else {
            var at = -1
            for (i in source.indices) {
                if (source[i].key() == now.key()) {
                    at = i
                    break
                }
            }
            next.addAll(source.subList(at + 1, source.size))
        }
        queue.clear()
        queue.addAll(past)
        queue.add(now)
        queue.addAll(next)
        queue.addAll(suggested)
        index = past.size
        back.clear()
        for (i in 0 until index) back.push(i)
        upcoming = -1
        if (queuedNext >= 0) queuedNext = -2
        dropAhead()
    }

    /** The song played before this one; with none, the one before it in the list. */
    private fun previous(): Int {
        while (!back.isEmpty()) {
            val i = back.pop()
            if (i >= 0 && i < queue.size && i != index) return i
        }
        return (index - 1 + queue.size) % queue.size
    }

    /**
     * The song playing, how far it got and the queue it is in, so play after Sonora was closed carries on from
     * there and the widget goes on showing it. The queue can be hundreds of songs: it is kept apart and written
     * only when it is another one.
     */
    private var placeStamp = ""
    private var placeFrom = 0
    private var placeTo = 0

    private fun savePlace() {
        val now = current ?: return
        savedAt = SystemClock.elapsedRealtime()
        val edit = getSharedPreferences("playback", 0).edit()
            .putString("key", now.key())
            .putLong("position", position)
            .putLong("duration", duration)
            .putString("track", now.json().toString())
        val n = queue.size
        if (index >= 0 && index < n) {
            var hash = 1
            for (t in queue) hash = 31 * hash + t.key().hashCode()
            val stamp = "$n:$hash"
            if (stamp != placeStamp || index < placeFrom || index >= placeTo) {
                placeStamp = stamp
                placeFrom = if (n <= 600) 0 else max(0, index - 100)
                placeTo = min(n, placeFrom + 600)
                val a = JSONArray()
                for (i in placeFrom until placeTo) a.put(queue[i].json())
                getSharedPreferences("playback_queue", 0).edit().putString("queue", a.toString()).apply()
            }
            edit.putInt("index", index - placeFrom)
        } else {
            edit.remove("index")
        }
        edit.apply()
    }

    /**
     * The queue last left, with where its song stands in it put in `at`; null when no song was left or its service
     * is signed out. A song whose queue is not to be had comes first, and the library follows it.
     */
    private fun lastQueue(at: IntArray): MutableList<Track>? {
        val last = lastTrack(this)
        if (last == null || !SonoraWidget.signedIn(this, last.source)) return null
        val kept = ArrayList<Track>()
        try {
            val a = JSONArray(getSharedPreferences("playback_queue", 0).getString("queue", "[]"))
            for (i in 0 until a.length()) kept.add(Track.from(a.getJSONObject(i)))
        } catch (e: Exception) {
            kept.clear()
        }
        val i = getSharedPreferences("playback", 0).getInt("index", -1)
        if (i >= 0 && i < kept.size && kept[i].key() == last.key()) {
            at[0] = i
            return kept
        }
        val rest = Library.anySongs(this)
        rest.removeIf { it.key() == last.key() }
        rest.add(0, last)
        at[0] = 0
        return rest
    }

    private var readyChecked = 0L
    private var readyPending = false

    /**
     * Whether the screen is on: with nobody looking, the half-second tick keeps its time but tells neither the
     * window nor the home screen widget. (Whether Sonora's window is on screen is [watched].)
     */
    @Volatile
    private var lit = true

    // ---- Closing in the background -----------------------------------------------------------------

    /**
     * Since when nothing has played with the window out of sight, on the elapsed clock (which runs on while the
     * phone sleeps), or 0.
     */
    private var stillSince = 0L

    /** Whether a car's media service is bound here: the car may want the player while it shows nothing. */
    private var carBound = false

    /**
     * Whether the player is idle in a way that may close it: paused, out of sight, with no car, cast or other app's
     * interruption still waiting on it.
     */
    private fun idleOutOfSight(): Boolean =
        !playing && !loading && !skipping && !watched && !carBound && interruptedAt == 0L && !resumeOnFocus &&
            !Casting.connected()

    /** Closes the player as the notification's own dismissal does. */
    private fun close(why: String) {
        Log.i("Sonora", "player closed: $why")
        stopSelf()
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent) {
            lit = Intent.ACTION_SCREEN_ON == i.action
            if (lit) SonoraWidget.update(this@PlaybackService)
        }
    }
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            pause()
        }
    }

    private val sleeper = Runnable {
        sleepAt = 0
        if (playing || loading) pause()
        publish(0)
    }

    /** Whether `songs` is the queue as it stands, so picking one of them is a move within it. */
    private fun sameQueue(songs: List<Track>): Boolean {
        if (songs.size < 2 || songs.size != queue.size) return false
        for (i in songs.indices) if (songs[i].key() != queue[i].key()) return false
        return true
    }

    override fun onCreate() {
        super.onCreate()
        active = this
        Tuning.apply(this)
        SpotifyRemote.listen(this::remoteState)
        audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener({ change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        val was = playing || loading || resumeOnFocus
                        main.removeCallbacks(resumeSoon)
                        resumeOnFocus = false
                        pause()
                        if (was) interrupted()
                    }
                    // A short announcement, as a navigation app's: the focus is kept, so Sonora hears when it is over.
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        val resume = playing || loading || resumeOnFocus
                        main.removeCallbacks(resumeSoon)
                        pause(true)
                        resumeOnFocus = resume
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                        media?.setVolume(0.2f * gain, 0.2f * gain)
                        streamed?.volume(0.2f)
                        aheadMedia?.setVolume(0.2f * aheadSong!!.gain, 0.2f * aheadSong!!.gain)
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        media?.setVolume(gain, gain)
                        streamed?.volume(1f)
                        aheadMedia?.setVolume(aheadSong!!.gain, aheadSong!!.gain)
                        if (resumeOnFocus) {
                            main.removeCallbacks(resumeSoon)
                            main.postDelayed(resumeSoon, RESUME_AFTER)
                        }
                    }
                }
            }, main).build()
        wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sonora:playback")
        wake.setReferenceCounted(false)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                "playback",
                getString(R.string.notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        session = MediaSession(this, "Sonora")
        session.setCallback(object : MediaSession.Callback() {
            // A car that connects asks to go on: with nothing loaded, that is the songs played last.
            override fun onPlay() {
                if (current == null || queue.isEmpty()) AutoService.playSearch(applicationContext, "") else resume()
            }

            override fun onPlayFromMediaId(id: String?, extras: Bundle?) {
                AutoService.play(applicationContext, id)
            }

            override fun onPlayFromSearch(query: String?, extras: Bundle?) {
                AutoService.playSearch(applicationContext, query)
            }

            override fun onSkipToQueueItem(id: Long) {
                val to = id.toInt()
                if (to >= 0 && to < queue.size && to != index) skip(to - index)
            }

            // The keys a car shows beside its own: shuffle, the heart and repeat.
            override fun onCustomAction(action: String, extras: Bundle?) {
                if ("shuffle" == action) {
                    shuffle = !shuffle
                    reorder(false)
                } else if ("repeat" == action) {
                    repeat = (repeat + 1) % 3
                } else if ("like" == action && current != null) {
                    likes().toggleFavorite(current)
                } else {
                    return
                }
                publish(0)
                SonoraWidget.refresh(this@PlaybackService)
            }

            override fun onPause() {
                pause()
            }

            override fun onSkipToNext() {
                skip(1)
            }

            override fun onSkipToPrevious() {
                skip(-1)
            }

            override fun onSeekTo(p: Long) {
                seekTo(p)
            }

            override fun onStop() {
                stopSelf()
            }
        }, main)
        session.isActive = true
        lit = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive
        val onOff = IntentFilter(Intent.ACTION_SCREEN_ON)
        onOff.addAction(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screen, onOff, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screen, onOff)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        }
        // The page is made when a song first needs it: most YouTube songs play as sound alone and never do.
        player = YouTubePlayer(this)
        main.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val action = intent.action
        when (action) {
            "queue" -> try {
                val handed = synchronized(PlaybackService::class.java) { pending.also { pending = null } }
                if (handed == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val to = max(0, min(intent.getIntExtra("index", 0), handed.size - 1))
                val fallback = synchronized(PlaybackService::class.java) { radioFallback.also { radioFallback = null } }
                // A song picked from the queue itself moves on to it: the history and the similar songs stay.
                if (current != null && to != index && sameQueue(handed)) {
                    remember()
                    index = to
                    upcoming = -1
                    current = queue[index]
                    ensureForeground()
                    playCurrent()
                    return START_NOT_STICKY
                }
                queue.clear()
                queue.addAll(handed)
                back.clear()
                if (queue.isEmpty()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                index = to
                endRadio()
                radioSeed = queue[0]
                pickSeeds()
                source.clear()
                source.addAll(queue)
                if (shuffle) reorder(true)
                current = queue[index]
                ensureForeground()
                playCurrent()
                if (runsLow()) extendRadio(fallback, null)
            } catch (e: Exception) {
                fail("queue_invalid")
                stopSelf()
            }
            "toggle" -> if (current == null || queue.isEmpty()) {
                widget(intent)
            } else if (playing || loading) {
                pause()
            } else {
                resume()
            }
            "pause" -> pause()
            "next" -> skip(1)
            "previous" -> skip(-1)
            "shuffle" -> {
                shuffle = !shuffle
                reorder(false)
                publish(0)
            }
            "repeat" -> {
                repeat = (repeat + 1) % 3
                publish(0)
            }
            "stop" -> stopSelf()
            else -> if (action != null && action.startsWith("widget_")) widget(intent)
        }
        return START_NOT_STICKY
    }

    /** Buttons on the home screen widget; with nothing loaded they start the songs played last. */
    private fun widget(intent: Intent) {
        ensureForeground()
        val action = intent.action
        // Shuffle and repeat only change how the queue goes on; they start nothing.
        if ("widget_shuffle" == action || "widget_repeat" == action) {
            if ("widget_shuffle" == action) {
                shuffle = !shuffle
                reorder(false)
            } else {
                repeat = (repeat + 1) % 3
            }
            publish(0)
            SonoraWidget.refresh(this)
            if (!playing && !loading) {
                stopForeground(STOP_FOREGROUND_DETACH)
                foreground = false
                if (current == null) stopSelf()
            }
            return
        }
        // A pause shortcut never starts anything.
        if ("widget_pause" == action) {
            if (playing || loading) pause()
            if (!playing && !loading) {
                stopForeground(STOP_FOREGROUND_DETACH)
                foreground = false
                if (current == null) stopSelf()
            }
            return
        }
        var start: MutableList<Track>? = null
        var at = 0
        var left = false
        if ("widget_recent" == action) {
            val recent = ArrayList<Track>()
            start = recent
            at = intent.getIntExtra("index", 0)
            try {
                val a = JSONArray(intent.getStringExtra("tracks"))
                for (i in 0 until a.length()) recent.add(Track.from(a.getJSONObject(i)))
            } catch (ignored: Exception) {
            }
        } else if (current == null || queue.isEmpty()) {
            // With nothing loaded, play goes on with the song last left, in the queue it was in.
            val stood = intArrayOf(0)
            start = lastQueue(stood)
            if (start != null) {
                at = stood[0]
                left = true
                Log.i(
                    "Sonora",
                    "nothing loaded: goes on with the song last left, " + (at + 1) + " of " + start.size +
                        " in its queue",
                )
            } else {
                start = Library.anySongs(this)
            }
        }
        if (start != null) {
            if (start.isEmpty()) {
                stopSelf()
                return
            }
            endRadio()
            queue.clear()
            queue.addAll(start)
            back.clear()
            index = max(0, min(at, queue.size - 1))
            val picked = queue[index]
            current = picked
            radioSeed = queue[0]
            pickSeeds()
            source.clear()
            source.addAll(queue)
            if (shuffle && !left) reorder(true)
            if ("widget_recent" != action) {
                // The song last left goes on from where it was.
                val place = getSharedPreferences("playback", 0)
                val at2 = place.getLong("position", 0)
                if (picked.key() == place.getString("key", "") && at2 > 5000 &&
                    (picked.duration <= 0 || at2 < picked.duration - 5000)
                ) {
                    startAt = at2
                }
            } else if (intent.getLongExtra("at", 0) > 0) {
                // A song taken over from the computer goes on from where it was there.
                startAt = intent.getLongExtra("at", 0)
            }
            playCurrent()
            return
        }
        when (action) {
            "widget_toggle" -> if (playing || loading) pause() else resume()
            "widget_play" -> if (!playing && !loading) resume()
            "widget_next" -> skip(1)
            "widget_previous" -> skip(-1)
        }
        if (!playing && !loading && foreground) {
            stopForeground(STOP_FOREGROUND_DETACH)
            foreground = false
        }
    }

    private fun ensureForeground() {
        startForeground(NOTIFICATION, notification())
        foreground = true
    }

    private fun releaseMedia() {
        streamed?.release()
        streamed = null
        media?.release()
        media = null
        song?.close()
        song = null
        gain = 1f
    }

    // ---- A YouTube song as sound only ---------------------------------------------------------------

    /**
     * Whether the YouTube song now playing plays in the player page, for its picture; else its audio stream plays
     * by itself, as the desktop plays it.
     */
    private var pagePlays = false

    /** A song whose audio stream could not be played, which the player page plays instead. */
    private var pageFor: String? = null
    private var song: YouTubeAudio.Song? = null

    /** How far the song is turned down to the level every song plays at. */
    private var gain = 1f

    private fun videoWanted(): Boolean = getSharedPreferences("view", 0).getBoolean("show_video", true)

    /**
     * A song on the user's own Jellyfin, Plex or Subsonic server plays straight from it.
     *
     * `whole` asks first for what the segment player plays: Apple Music's full song, and Tidal's best quality when
     * the listener chose it. Without it, or when that cannot be had, the preview or the single file plays.
     */
    private fun playServer(token: Int, from: Long, whole: Boolean = true) {
        val now = current!!
        // Tidal is asked where the song is first, which is the network's to answer, so not on this thread.
        // A whole Deezer song is read as the desktop reads it and plays in the player the fetched songs play in;
        // the preview Deezer publishes plays when the account is given no whole song.
        if (whole && now.source == "deezer") {
            preview = false
            playAudio(token, from)
            return
        }
        // Apple Music plays whole through the phone's own Widevine when the account may stream the song.
        // Tidal's best quality comes as DASH segments, which the same player joins.
        if (now.source == "tidal" || WebAccount.`is`(now.source)) {
            val asked = now
            preview = false
            Thread({
                var found: String? = null
                var problem = "server_open"
                var opened: WebMusic.Whole? = null
                val segments: String? =
                    if (whole && asked.source == "tidal") MediaServer.tidalDash(this, asked) else null
                if (whole && asked.source == "applemusic") {
                    try {
                        val quality = YouTubeAudio.quality(this)
                        opened = WebMusic.whole(this, asked.id, quality == "low" || quality == "normal")
                    } catch (e: Exception) {
                        val why = if (e is IOException) e.message.toString() else e.javaClass.simpleName
                        Log.w(
                            "Sonora",
                            "apple whole song unavailable: " +
                                if (why.matches(Regex("[0-9A-Za-z_ ]{1,40}"))) why else "error",
                        )
                    }
                }
                if (opened == null && segments == null) {
                    try {
                        found = MediaServer.stream(this, asked)
                    } catch (e: Exception) {
                        if ("preview" == e.message) {
                            problem = "tidal_preview"
                        } else if ("no_stream" == e.message) {
                            problem = "tidal_no_stream"
                        }
                    }
                }
                val url = found
                val reason = problem
                val wholeSong = opened
                main.post {
                    if (token != generation) return@post
                    preview = wholeSong == null && segments == null && url != null && WebAccount.`is`(asked.source)
                    if (wholeSong != null || segments != null) {
                        playStreamed(wholeSong, segments, token, from)
                    } else if (url == null) {
                        fail(reason)
                    } else {
                        playServerFrom(url, token, from)
                    }
                }
            }, "sonora-tidal").start()
            return
        }
        // A downloaded song plays from its file and asks the server for nothing.
        val kept = Offline.file(this, now)
        if (kept != null) {
            Log.i("Sonora", "downloaded file plays " + now.source)
            playServerFrom(kept.path, token, from)
            return
        }
        try {
            playServerFrom(MediaServer.stream(this, now), token, from)
        } catch (e: Exception) {
            fail("server_open")
        }
    }

    /**
     * A whole Apple Music song, which the phone's own Widevine licenses and decrypts as it plays, or a Tidal song
     * from its DASH manifest. Nothing of either is kept.
     */
    private fun playStreamed(whole: WebMusic.Whole?, segments: String?, token: Int, from: Long) {
        var began = false
        val named = if (segments != null) "tidal" else "apple"
        val asked = current
        try {
            val events = object : StreamPlayer.Events {
                override fun ready(length: Long) {
                    if (token != generation) return
                    began = true
                    if (length > 0) duration = length
                    loading = false
                    playing = true
                    unplayable = 0
                    updateMetadata()
                    publish(0)
                }

                override fun ended() {
                    if (token == generation) this@PlaybackService.ended()
                }

                override fun failed(reason: String) {
                    if (token != generation) return
                    Log.w("Sonora", "$named segment stream failed: $reason")
                    // A song that never started falls back to its preview or its single file; one that broke off
                    // midway says so.
                    // A song that broke off midway is asked for once more and taken up where it stopped.
                    if (whole != null) WebMusic.forgetWhole(asked!!.id)
                    if (began && retried != token) {
                        retried = token
                        val at = position
                        releaseMedia()
                        loading = true
                        publish(0)
                        playServer(token, at, true)
                    } else if (began) {
                        fail(named + "_" + reason)
                    } else {
                        releaseMedia()
                        playServer(token, from, false)
                    }
                }
            }
            streamed = if (segments != null) {
                StreamPlayer.dash(this, segments, from, events)
            } else {
                StreamPlayer.apple(this, whole, from, events)
            }
        } catch (e: Exception) {
            Log.w("Sonora", named + " player: " + e.javaClass.simpleName)
            releaseMedia()
            playServer(token, from, false)
        }
    }

    /**
     * A radio station plays from its stream, which is looked for first when the station gives a playlist file
     * naming it.
     */
    private fun playRadio(token: Int) {
        val asked = current
        Thread({
            val url = Radio.resolve(asked!!.id)
            main.post { if (token == generation) playServerFrom(url, token, 0) }
        }, "sonora-radio").start()
    }

    private fun playServerFrom(url: String?, token: Int, from: Long) {
        var began = false
        try {
            val created = MediaPlayer()
            created.audioSessionId = Tuning.session(applicationContext)
            media = created
            created.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            )
            created.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
            created.setDataSource(url)
            created.setOnPreparedListener { p ->
                if (token != generation) return@setOnPreparedListener
                if (p.duration > 0) duration = p.duration.toLong()
                if (from > 0 && from < duration - 1000) p.seekTo(from, MediaPlayer.SEEK_CLOSEST)
                loading = false
                p.start()
                playing = true
                began = true
                unplayable = 0
                updateMetadata()
                publish(0)
            }
            created.setOnCompletionListener { if (token == generation) ended() }
            created.setOnErrorListener { _, what, extra ->
                if (token != generation) return@setOnErrorListener true
                // A stream that breaks off, as on a network that drops for a moment, is asked for once more and
                // taken up where it stopped; a station has no place to return to and starts where it is now.
                if (url != null && url.startsWith("http") && retried != token && current != null) {
                    retried = token
                    val station = current!!.source == "radio"
                    val at = if (station) 0L else if (began) max(0L, position) else from
                    Log.w("Sonora", "stream broke off ($what/$extra), asked for again at ${at}ms")
                    releaseMedia()
                    loading = true
                    publish(0)
                    main.postDelayed({
                        if (token != generation || current == null) return@postDelayed
                        if (station) playRadio(token) else playServer(token, at, false)
                    }, 1500)
                    return@setOnErrorListener true
                }
                fail("server_error:$what/$extra")
                true
            }
            created.prepareAsync()
        } catch (e: Exception) {
            fail("server_open")
        }
    }

    /** The sound of a song Sonora fetches itself, from the service it is of. */
    @Throws(Exception::class)
    private fun open(source: String, id: String): YouTubeAudio.Song =
        if (source == "deezer") DeezerAudio.open(this, id) else YouTubeAudio.open(this, id)

    /** Plays the audio stream of the YouTube song from the given place. */
    private fun playAudio(token: Int, from: Long) {
        val id = current!!.id
        val began = SystemClock.elapsedRealtime()
        val source = current!!.source
        val opener = Thread({
            val opened: YouTubeAudio.Song
            try {
                opened = open(source, id)
            } catch (e: Exception) {
                val code = SyncDiagnostics.code(e)
                main.post {
                    if (token == generation) {
                        audioFailed("open:" + code + (if (source == "youtube") " " + e.message else ""), from)
                    }
                }
                return@Thread
            }
            main.post {
                if (token != generation) {
                    opened.close()
                    return@post
                }
                Log.i("Sonora", source + " audio named after " + (SystemClock.elapsedRealtime() - began) + "ms")
                try {
                    val created = MediaPlayer()
                    created.audioSessionId = Tuning.session(applicationContext)
                    media = created
                    song = opened
                    gain = opened.gain
                    created.setAudioAttributes(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
                    )
                    created.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
                    val file = opened.file
                    if (file != null) created.setDataSource(file.path) else created.setDataSource(opened.stream)
                    created.setVolume(gain, gain)
                    created.setOnPreparedListener { p ->
                        if (token != generation) return@setOnPreparedListener
                        duration = p.duration.toLong()
                        if (from > 0 && from < duration - 1000) p.seekTo(from, MediaPlayer.SEEK_CLOSEST)
                        loading = false
                        p.start()
                        playing = true
                        unplayable = 0
                        Log.i(
                            "Sonora",
                            source + " audio sounding after " + (SystemClock.elapsedRealtime() - began) +
                                "ms, gain " + gain,
                        )
                        updateMetadata()
                        publish(0)
                    }
                    listen(created, token)
                    created.prepareAsync()
                } catch (e: Exception) {
                    audioFailed("media_open $e", from)
                }
            }
        }, "youtube-open")
        opener.isDaemon = true
        opener.start()
    }

    private fun listen(player: MediaPlayer, token: Int) {
        player.setOnCompletionListener {
            if (token == generation && !join()) {
                Log.i("Sonora", "ended youtube audio " + current!!.id)
                ended()
            }
        }
        player.setOnErrorListener { _, what, extra ->
            if (token == generation) audioFailed("player:$what/$extra", max(0, position))
            true
        }
    }

    // ---- The next song, fetched ahead and joined without a gap -------------------------------------

    private var aheadKey: String? = null
    private var aheadSong: YouTubeAudio.Song? = null
    private var aheadMedia: MediaPlayer? = null
    private var aheadReady = false

    /** The song that plays after this one by itself, or null when nothing does or it is not known yet. */
    private fun following(): Track? {
        if (repeat == 2 || queue.isEmpty() || skipping) return null
        if (atEnd()) return if (radioStaged.isEmpty()) null else radioStaged[0]
        return queue[upcoming()]
    }

    /**
     * Takes back the song lined up behind the current one, as when a change of repeat or of the queue names
     * another.
     */
    private fun dropAhead() {
        val lined = aheadMedia
        if (lined != null) {
            val sounding = media
            if (sounding != null && aheadReady) {
                try {
                    sounding.setNextMediaPlayer(null)
                } catch (ignored: Exception) {
                }
            }
            lined.release()
            aheadMedia = null
        }
        aheadSong?.close()
        aheadSong = null
        aheadKey = null
        aheadReady = false
    }

    /** Near a song's end, fetches the next one's audio and lines it up, so it starts on the last sample of this one. */
    private fun maybeAhead() {
        val now = current
        val local = now != null && now.source == "local"
        if (now == null || !(local || now.source == "youtube" || now.source == "deezer") || (!local && pagePlays) ||
            media == null || loading
        ) {
            if (aheadKey != null && !loading) dropAhead()
            return
        }
        val to = following()
        if (aheadKey != null) {
            if (to == null || to.key() != aheadKey) dropAhead()
            return
        }
        if (!playing || to == null || duration <= 0 || duration - position > AHEAD) return
        // A file on the phone is opened at once; one of the phone's songs is joined only to another of them.
        if (local) {
            if (to.source == "local" && to.key() != now.key()) aheadLocal(to)
            return
        }
        // A YouTube song is left to its page when that plays it. A whole Deezer song is lined up only behind one
        // that plays whole itself.
        val deezer = to.source == "deezer" && !preview && song != null
        if (to.key() == now.key() ||
            !(deezer || (to.source == "youtube" && !videoWanted() && to.key() != pageFor))
        ) {
            return
        }
        val key = to.key()
        val id = to.id
        aheadKey = key
        Log.i("Sonora", "youtube audio ahead $id")
        val opener = Thread({
            val opened: YouTubeAudio.Song
            // A song that cannot be fetched ahead is left to its own turn, where the page can play it.
            try {
                opened = open(to.source, id)
            } catch (e: Exception) {
                Log.w("Sonora", "audio ahead failed " + SyncDiagnostics.code(e))
                return@Thread
            }
            main.post {
                if (key != aheadKey || aheadSong != null || media == null) {
                    opened.close()
                    return@post
                }
                try {
                    val created = MediaPlayer()
                    created.audioSessionId = Tuning.session(applicationContext)
                    aheadMedia = created
                    aheadSong = opened
                    created.setAudioAttributes(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
                    )
                    created.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
                    val file = opened.file
                    if (file != null) created.setDataSource(file.path) else created.setDataSource(opened.stream)
                    created.setVolume(opened.gain, opened.gain)
                    created.setOnPreparedListener { p ->
                        val sounding = media
                        if (aheadMedia !== p || sounding == null) return@setOnPreparedListener
                        try {
                            sounding.setNextMediaPlayer(p)
                            aheadReady = true
                            Log.i("Sonora", "youtube audio lined up $id")
                        } catch (e: Exception) {
                            dropAhead()
                        }
                    }
                    // What broke before the join is not joined; the song is fetched again when its turn comes.
                    created.setOnErrorListener { p, what, extra ->
                        if (aheadMedia === p) {
                            Log.w("Sonora", "youtube audio ahead broke $what/$extra")
                            p.release()
                            aheadMedia = null
                            aheadSong!!.close()
                            aheadSong = null
                            aheadReady = false
                        }
                        true
                    }
                    created.prepareAsync()
                } catch (e: Exception) {
                    dropAhead()
                    aheadKey = key
                }
            }
        }, "youtube-ahead")
        opener.isDaemon = true
        opener.start()
    }

    private fun aheadLocal(to: Track) {
        val key = to.key()
        aheadKey = key
        try {
            val created = MediaPlayer()
            created.audioSessionId = Tuning.session(applicationContext)
            aheadMedia = created
            created.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            )
            created.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
            created.setDataSource(this, Uri.parse(to.id))
            created.setOnPreparedListener { p ->
                val sounding = media
                if (aheadMedia !== p || sounding == null) return@setOnPreparedListener
                try {
                    sounding.setNextMediaPlayer(p)
                    aheadReady = true
                    Log.i("Sonora", "local song lined up")
                } catch (e: Exception) {
                    dropAhead()
                    aheadKey = key
                }
            }
            // A file that will not open ahead is left to its own turn, which says what is wrong with it.
            created.setOnErrorListener { p, _, _ ->
                if (aheadMedia === p) {
                    p.release()
                    aheadMedia = null
                    aheadReady = false
                }
                true
            }
            created.prepareAsync()
        } catch (e: Exception) {
            dropAhead()
            aheadKey = key
        }
    }

    /**
     * The current song ended with the next one lined up behind it: that one is already sounding, and becomes
     * current.
     */
    private fun join(): Boolean {
        if (aheadMedia == null || !aheadReady || repeat == 2 || skipping) {
            dropAhead()
            return false
        }
        if (atEnd()) {
            if (radioStaged.isEmpty() || radioStaged[0].key() != aheadKey) {
                dropAhead()
                return false
            }
            takeStaged()
        }
        val next = upcoming()
        if (next == index || queue[next].key() != aheadKey) {
            dropAhead()
            return false
        }
        remember()
        val old = media
        val oldSong = song
        val joined = aheadMedia!!
        val joinedSong = aheadSong
        media = joined
        song = joinedSong
        gain = if (joinedSong == null) 1f else joinedSong.gain
        aheadMedia = null
        aheadSong = null
        aheadKey = null
        aheadReady = false
        old?.release()
        oldSong?.close()
        val token = ++generation
        index = next
        val now = queue[index]
        current = now
        position = 0
        upcoming = -1
        queuedNext = -1
        pagePlays = false
        unplayable = 0
        try {
            duration = joined.duration.toLong()
            if (!joined.isPlaying) joined.start()
        } catch (e: IllegalStateException) {
            playCurrent()
            return true
        }
        if (joinedSong == null) {
            joined.setOnCompletionListener { if (token == generation && !join()) ended() }
            joined.setOnErrorListener { _, what, extra ->
                if (token == generation) fail("media_error:$what/$extra")
                true
            }
        } else {
            listen(joined, token)
        }
        playing = true
        loading = false
        Library(this).record(now)
        WriteBack.started(this, now)
        Scrobbler.began(this, now, 0)
        Log.i(
            "Sonora",
            if (joinedSong == null) "joined local song" else "joined youtube audio " + now.id + ", gain " + gain,
        )
        updateMetadata()
        publish(0)
        return true
    }

    /** The audio stream did not play: the song plays in the player page from the same place, as it did before. */
    private fun audioFailed(reason: String, from: Long) {
        if (current?.source == "deezer") {
            val token = generation
            Log.w(
                "Sonora",
                "deezer whole song failed (" +
                    (if (reason.startsWith("open:")) reason.substring(5) else "player") + ")",
            )
            // One that broke off midway is asked for once more where it stopped; one that never started plays its
            // preview.
            val began = !reason.startsWith("open:") && from > 1000
            releaseMedia()
            loading = true
            publish(0)
            if (began && retried != token) {
                retried = token
                playAudio(token, from)
            } else {
                playServer(token, if (began) 0L else from, false)
            }
            return
        }
        Log.w("Sonora", "youtube audio failed ($reason), the page plays it")
        SyncDiagnostics.record(this, "playback", "youtube", "audio_stream", -1, "play")
        pageFor = current!!.key()
        startAt = from
        playCurrent()
    }

    private fun playCurrent() {
        yielded = false
        main.removeCallbacks(settle)
        main.removeCallbacks(parkLater)
        parked = -1
        skipping = false
        if (queue.isEmpty()) return
        // A song of YouTube Music's does not play once its account is signed out.
        if (queue[index].source == "youtube" && !YouTubeAccount.signedIn(this)) {
            current = queue[index]
            fail("youtube_signed_out")
            return
        }
        val token = ++generation
        Log.i("Sonora", "play " + index + "/" + queue.size + " " + queue[index].key() + " " + queue[index].title)
        dropAhead()
        releaseMedia()
        val now = queue[index]
        current = now
        position = 0
        duration = now.duration
        playing = false
        loading = true
        upcoming = -1
        queuedNext = -1
        viaRemote = false
        remoteAsking = false
        readyChecked = SystemClock.elapsedRealtime() - READY_EVERY + 5000
        val from = startAt
        startAt = 0
        seekOnStart = from
        val youtube = now.source == "youtube"
        pagePlays = youtube && (videoWanted() || now.key() == pageFor)
        // A YouTube song after another plays in the same player.
        if (!pagePlays) {
            video("close")
            player?.retire()
        }
        ensureForeground()
        Library(this).record(now)
        WriteBack.started(this, now)
        Scrobbler.began(this, now, from)
        if (pagePlays) {
            releaseWake()
            audio.abandonAudioFocusRequest(focus)
            updateMetadata()
            loading = false
            video("load")
            publish(0)
            return
        }
        if (now.source == "spotify") {
            // The Spotify app takes audio focus itself; holding it here would pause the app.
            audio.abandonAudioFocusRequest(focus)
            acquireWake()
            updateMetadata()
            publish(0)
            seekOnStart = 0
            position = from
            asked = SystemClock.elapsedRealtime()
            playSpotify(now.id, now.title, token, from)
        } else {
            if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                fail("audio_focus")
                return
            }
            acquireWake()
            updateMetadata()
            publish(0)
            if (youtube) {
                seekOnStart = 0
                position = from
                playAudio(token, from)
            } else if (now.source == Radio.SOURCE) {
                seekOnStart = 0
                position = 0
                playRadio(token)
            } else if (MediaServer.`is`(now.source)) {
                seekOnStart = 0
                position = from
                playServer(token, from)
            } else {
                try {
                    val created = MediaPlayer()
                    created.audioSessionId = Tuning.session(applicationContext)
                    media = created
                    created.setAudioAttributes(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
                    )
                    created.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
                    created.setDataSource(this, Uri.parse(now.id))
                    created.setOnPreparedListener { p ->
                        if (token != generation) return@setOnPreparedListener
                        duration = p.duration.toLong()
                        loading = false
                        p.start()
                        playing = true
                        updateMetadata()
                        publish(0)
                    }
                    created.setOnCompletionListener { if (token == generation && !join()) ended() }
                    created.setOnErrorListener { _, what, extra ->
                        if (token == generation) fail("media_error:$what/$extra")
                        true
                    }
                    created.prepareAsync()
                } catch (e: Exception) {
                    fail("media_open")
                }
            }
        }
        main.postDelayed({ if (token == generation && loading) fail("load_timeout") }, 45000)
    }

    // ---- Spotify's App Remote ----------------------------------------------------------------------

    /** Whether the Spotify app took the song through its App Remote, which then reports its state. */
    private var viaRemote = false
    private var remoteSeen = false
    private var remoteAsking = false
    private var remoteUri = ""
    private var remotePosition = 0L
    private var remoteAt = 0L

    /** Plays in the Spotify app on this phone, through its own App Remote. */
    private fun playSpotify(id: String, title: String, token: Int, at: Long) {
        viaRemote = false
        remoteSeen = false
        remoteAsking = true
        SpotifyRemote.connect(this, false) { ok ->
            main.post {
                if (token != generation) return@post
                if (!ok) {
                    remoteAgain(id, title, token, at, 0)
                    return@post
                }
                SpotifyRemote.play(id, at) { took ->
                    if (token != generation) return@play
                    if (!took) {
                        remoteAgain(id, title, token, at, 0)
                        return@play
                    }
                    remoteAsking = false
                    viaRemote = true
                    sent = token
                    remoteUri = id
                    Log.i("Sonora", "spotify remote accepted after " + (SystemClock.elapsedRealtime() - asked) + "ms")
                }
            }
        }
    }

    /**
     * As the user's own app there is only the Spotify app on this phone to ask: it is woken and asked again for a
     * while, since a closed app takes some seconds to answer, and after that the song counts as not playable.
     */
    private fun remoteAgain(id: String, title: String, token: Int, at: Long, attempt: Int) {
        if (attempt >= 8) {
            remoteAsking = false
            fail("spotify_remote_unavailable")
            return
        }
        if (attempt == 0) wakeSpotify(KeyEvent.KEYCODE_MEDIA_PAUSE)
        main.postDelayed({
            if (token != generation) return@postDelayed
            SpotifyRemote.connect(this, false) { ok ->
                main.post {
                    if (token != generation) return@post
                    if (!ok) {
                        remoteAgain(id, title, token, at, attempt + 1)
                        return@post
                    }
                    SpotifyRemote.play(id, at) { took ->
                        if (token != generation) return@play
                        if (!took) {
                            remoteAgain(id, title, token, at, attempt + 1)
                            return@play
                        }
                        remoteAsking = false
                        viaRemote = true
                        sent = token
                        remoteUri = id
                    }
                }
            }
        }, 1500)
    }

    /** What the Spotify app says it plays, as it changes. */
    private fun remoteState(s: SpotifyRemote.State) {
        // The Spotify app goes on reporting the song once the computer plays it: that is not this phone playing.
        if (yielded) return
        val ours = current
        if (!viaRemote || ours == null || ours.source != "spotify" || skipping) return
        // A song Spotify relinked to another id is still ours: it is known by its title until it first plays.
        val mine = s.uri == remoteUri ||
            (!remoteSeen && !s.title.isEmpty() && s.title.equals(ours.title, ignoreCase = true))
        if (!mine) {
            if (!remoteSeen) return // The app still shows the song before ours.
            if (queuedNext >= 0 && queuedNext < queue.size && s.uri == queue[queuedNext].id) {
                advanced()
                remoteUri = s.uri
                remoteSeen = true
                remotePosition = s.position
                remoteAt = SystemClock.elapsedRealtime()
                return
            }
            Log.i("Sonora", "ended spotify, the app moved on")
            ended()
            return
        }
        remoteUri = s.uri
        remoteSeen = true
        val now = !s.paused
        if (now && loading) {
            Log.i("Sonora", "spotify sounding after " + (SystemClock.elapsedRealtime() - asked) + "ms")
        }
        position = s.position
        remotePosition = s.position
        remoteAt = SystemClock.elapsedRealtime()
        if (s.duration > 0 && s.duration != duration) {
            duration = s.duration
            updateMetadata()
        }
        // A song the app stops at its very end, with nothing after it, has ended.
        if (!now && playing && duration > 0 && s.position >= duration - 1500) {
            Log.i("Sonora", "ended spotify at its end")
            ended()
            return
        }
        // The Spotify app stops for another app's sound by itself; Sonora takes the song up again after it. A pause
        // asked for elsewhere, on the computer or in the Spotify app, looks the same at first, while Spotify's own
        // sound still fades: only sound that goes on after that is another app's.
        if (playing && !now && !loading) {
            val token = generation
            main.postDelayed({
                if (token != generation || current == null || playing || loading || interruptedAt != 0L) {
                    return@postDelayed
                }
                if (audio.isMusicActive || audio.mode != AudioManager.MODE_NORMAL) {
                    savePlace()
                    interrupted()
                }
            }, 1500)
        }
        val changed = playing != now
        playing = now
        if (now) loading = false
        if (changed) publish(0)
    }

    /** The generation whose play Spotify accepted, and when it was asked. */
    private var sent = -1
    private var asked = 0L

    private fun wakeSpotify(key: Int): Boolean {
        try {
            packageManager.getPackageInfo("com.spotify.music", 0)
        } catch (e: Exception) {
            return false
        }
        for (act in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            sendBroadcast(
                Intent(Intent.ACTION_MEDIA_BUTTON).setPackage("com.spotify.music")
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(act, key)),
            )
        }
        return true
    }

    private fun acquireWake() {
        if (!wake.isHeld) wake.acquire(10 * 60 * 1000L)
    }

    private fun releaseWake() {
        if (wake.isHeld) wake.release()
    }

    private fun ended() {
        WriteBack.finished(this, current, duration)
        Scrobbler.ended(this)
        if (repeat == 2) {
            playCurrent()
            return
        }
        if (!atEnd()) {
            remember()
            index = upcoming()
            playCurrent()
            return
        }
        // The queue is played through before its similar songs were found: they are waited for.
        if (takeStaged()) {
            remember()
            index = upcoming()
            playCurrent()
            return
        }
        if (radioSeed != null && radioFails < 3) {
            extendRadio(null, Runnable {
                if (takeStaged() || !atEnd()) {
                    remember()
                    index = upcoming()
                    playCurrent()
                } else {
                    finish()
                }
            })
            return
        }
        finish()
    }

    private fun finish() {
        playing = false
        loading = false
        position = duration
        releaseWake()
        audio.abandonAudioFocusRequest(focus)
        publish(0)
        stopForeground(STOP_FOREGROUND_DETACH)
        foreground = false
    }

    private var skipping = false
    private var skippedOn = false

    /** The presses have stopped: the song starts, and after a press of next the similar songs are found anew for it. */
    private val settle = Runnable {
        playCurrent()
        if (skippedOn) {
            skippedOn = false
            refreshRadio()
        }
    }

    private fun skip(direction: Int) {
        Log.i("Sonora", "skip $direction")
        if (queue.isEmpty()) return
        if (direction < 0 && position > leadIn() + 3000 && !skipping) {
            seekTo(0)
            return
        }
        if (!skipping) silence()
        skipping = true
        generation++
        // Next on the queue's last song goes on to the similar songs found for it, as the song's end does.
        if (direction > 0 && atEnd()) takeStaged()
        if (direction > 0) {
            remember()
            index = upcoming()
            skippedOn = true
        } else {
            index = previous()
        }
        val now = queue[index]
        current = now
        position = 0
        duration = now.duration
        playing = false
        loading = true
        updateMetadata()
        publish(0)
        main.removeCallbacks(settle)
        main.postDelayed(settle, SKIP_SETTLE)
    }

    /** Stops what plays now, at once: a Spotify song is paused in the app directly, not over the network. */
    private fun silence() {
        val now = current ?: return
        val stream = streamed
        val sound = media
        if (now.source == "spotify" && (playing || loading)) {
            wakeSpotify(KeyEvent.KEYCODE_MEDIA_PAUSE)
        } else if (pagePlays) {
            video("pause")
        } else if (stream != null) {
            stream.pause()
        } else if (sound != null) {
            try {
                sound.pause()
            } catch (ignored: IllegalStateException) {
            }
        }
    }

    /** The song after this one, chosen once, so a shuffle names the same song wherever it asks. */
    private fun upcoming(): Int {
        if (upcoming < 0 || upcoming >= queue.size || upcoming == index) upcoming = step(1)
        return upcoming
    }

    // ---- Station ---------------------------------------------------------------------------------

    private val radioWorker: ExecutorService = Executors.newSingleThreadExecutor()

    /**
     * The first song of the queue the user picked. Similar songs join the queue once few of its songs are left to
     * play, as on the computer: a song's own station for a queue of one song, where a press of next looks them up
     * anew, and for a list a blend of the stations of a few of its songs.
     */
    private var radioSeed: Track? = null
    private var radioFrom: Track? = null

    /** The YouTube Music song the station runs on: the seed itself, or its like there when it is from elsewhere. */
    private var radioId: String? = null

    /** The similar songs Sonora added by itself, by key, so a new look-up can take back those not played yet. */
    private val radioAdded = HashSet<String>()
    private var endChecks = 0

    /**
     * The songs a list's station is blended from, picked at random, and the one its next stretch starts at; null
     * for a queue of one song.
     */
    private var blendSeeds: List<Track>? = null
    private var blendAt = 0

    private fun pickSeeds() {
        blendSeeds = null
        blendAt = 0
        if (queue.size < 2) return
        val all = ArrayList(queue)
        all.shuffle()
        blendSeeds = ArrayList(all.subList(0, min(BLEND_SEEDS, all.size)))
    }

    /** How many songs are left to play after this one. */
    private fun ahead(): Int = queue.size - 1 - index

    private fun runsLow(): Boolean = repeat != 1 && ahead() < LOOKAHEAD

    private val radioStaged = ArrayList<Track>()

    /** Whether the song playing is the last the queue will play by itself. */
    private fun atEnd(): Boolean {
        if (repeat == 1) return false
        return index + 1 >= queue.size
    }

    /** Moves the similar songs kept aside into the queue; false when there are none. */
    private fun takeStaged(): Boolean {
        if (radioStaged.isEmpty()) return false
        queue.addAll(radioStaged)
        radioStaged.clear()
        upcoming = -1
        publish(0)
        return true
    }

    private var radioNext: String? = null
    private var radioPending = false
    private var radioToken = 0
    private var radioFails = 0
    private var radioAfter: Runnable? = null

    private fun endRadio() {
        radioToken++
        radioSeed = null
        radioFrom = null
        radioId = null
        radioNext = null
        radioPending = false
        radioFails = 0
        radioAfter = null
        radioStaged.clear()
        radioAdded.clear()
        heard.clear()
        shuffled.clear()
        blendSeeds = null
        blendAt = 0
    }

    /**
     * After a press of next in a queue of one song: the similar songs not played yet give way to those of the
     * song now playing. A list keeps its blend.
     */
    private fun refreshRadio() {
        if (blendSeeds != null || radioSeed == null || repeat == 1 || current == null ||
            !YouTubeAccount.signedIn(this)
        ) {
            return
        }
        radioToken++
        radioPending = false
        radioAfter = null
        radioFrom = null
        radioId = null
        radioNext = null
        radioFails = 0
        extendRadio(null, null, true)
    }

    /**
     * Adds the station's next stretch to the queue: YouTube's own continuation while it has one, otherwise the
     * station of the last song queued, as Spotify's station is served in one piece. Without a station at all the
     * songs the seed was picked among follow it, as before.
     */
    private fun extendRadio(fallback: List<Track>?, after: Runnable?, fresh: Boolean = false) {
        if (radioPending) {
            if (after != null) radioAfter = after
            return
        }
        if (radioSeed == null) {
            after?.run()
            return
        }
        // A radio station plays on by itself; no songs like it are looked for.
        if (current?.source == Radio.SOURCE) {
            after?.run()
            return
        }
        val seeds = blendSeeds
        val blend = seeds != null && !fresh
        // A list's station ends once every seed picked for it has had its stretch.
        if (blend && blendAt >= seeds!!.size) {
            after?.run()
            return
        }
        val round: List<Track>? =
            if (blend) ArrayList(seeds!!.subList(blendAt, min(blendAt + BLEND_WIDTH, seeds.size))) else null
        radioPending = true
        val token = radioToken
        val tube = YouTubeAccount.signedIn(this)
        val from: Track? = if (radioNext != null && radioFrom != null) radioFrom else current ?: lastStationSong()
        val continuation = if (blend) null else radioNext
        val station = if (!blend && radioNext != null) radioId else null
        radioWorker.execute {
            var found: List<Track> = ArrayList()
            var next: String? = null
            var on = station
            try {
                // Signed out of YouTube Music no station is asked of it: what was handed over follows instead.
                if (tube && round != null) {
                    val lanes = ArrayList<List<Track>>()
                    for (seed in round) {
                        try {
                            val id = tubeId(seed) ?: continue
                            val lane = station(id, null, null)
                            lane.removeIf { it.id == id || it.title.equals(seed.title, ignoreCase = true) }
                            lanes.add(lane)
                        } catch (e: Exception) {
                            Log.w("Sonora", "radio seed " + SyncDiagnostics.code(e))
                        }
                    }
                    found = deal(lanes)
                } else if (tube) {
                    if (on == null) on = tubeId(from!!)
                    if (on != null) {
                        val more = arrayOfNulls<String>(1)
                        found = station(on, continuation, more)
                        next = more[0]
                    }
                }
            } catch (e: Exception) {
                Log.w("Sonora", "radio " + SyncDiagnostics.code(e))
            }
            // An Apple Music song with no YouTube station to follow it is followed by Apple's own station for it.
            if (found.isEmpty() && round == null && from != null && from.source == "applemusic" &&
                WebAccount.signedIn(this, "applemusic")
            ) {
                try {
                    found = WebMusic.station(this, from.id, "radio$token")
                } catch (e: Exception) {
                    Log.w("Sonora", "apple station " + SyncDiagnostics.code(e))
                }
            }
            // A Deezer song is followed by Deezer's own mix for it, as on the desktop.
            if (found.isEmpty() && round == null && from != null && from.source == "deezer" &&
                WebAccount.signedIn(this, "deezer")
            ) {
                try {
                    found = WebMusic.deezerRadio(this, from.id)
                } catch (e: Exception) {
                    Log.w("Sonora", "deezer mix " + SyncDiagnostics.code(e))
                }
            }
            // A song from the listener's Jellyfin is followed by the server's own Instant Mix for it.
            if (found.isEmpty() && round == null && from != null && from.source == "jellyfin" &&
                MediaServer.ready(this, "jellyfin")
            ) {
                try {
                    found = MediaServer.mix(this, from)
                } catch (e: Exception) {
                    Log.w("Sonora", "jellyfin mix " + SyncDiagnostics.code(e))
                }
            }
            val got = found
            val more = next
            val ran = on
            main.post {
                if (token != radioToken) return@post
                radioPending = false
                // A new look-up takes the place of the similar songs not played yet, once it has found some.
                if (fresh && !got.isEmpty() && queuedNext < 0) {
                    val removed = ArrayList<Int>()
                    for (i in queue.size - 1 downTo index + 1) {
                        val key = queue[i].key()
                        if (radioAdded.contains(key) && !heard.contains(key)) {
                            queue.removeAt(i)
                            removed.add(i)
                        }
                    }
                    radioStaged.clear()
                    if (!removed.isEmpty()) moved(removed)
                }
                val have = HashSet<String>()
                for (t in queue) have.add(t.key())
                for (t in radioStaged) have.add(t.key())
                have.addAll(heard)
                // The stand-in for a song from elsewhere is that song again, and is left out.
                val other = round == null && from!!.source != "youtube"
                var added = 0
                for (t in got) {
                    if (other && (t.id == ran || t.title.equals(from!!.title, ignoreCase = true))) continue
                    if (have.add(t.key())) {
                        radioStaged.add(t)
                        radioAdded.add(t.key())
                        added++
                    }
                }
                if (added == 0 && fallback != null) {
                    for (t in fallback) {
                        if (have.add(t.key())) {
                            radioStaged.add(t)
                            radioAdded.add(t.key())
                            added++
                        }
                    }
                }
                if (round != null) {
                    blendAt += round.size
                } else {
                    radioFrom = if (more != null) from else null
                    radioNext = more
                    radioId = if (more != null) ran else null
                }
                // What was found shows in the queue at once, after the songs already there.
                if (added > 0) takeStaged()
                Log.i(
                    "Sonora",
                    "radio " + (if (round != null) "blend" else if (fresh) "fresh" else "station") + " +" + added +
                        ", " + ahead() + " ahead",
                )
                if (added > 0) radioFails = 0 else radioFails++
                val waiting = radioAfter
                radioAfter = null
                after?.run()
                waiting?.run()
            }
        }
    }

    /** The last queued song a station can start from. */
    private fun lastStationSong(): Track? {
        for (i in queue.size - 1 downTo 0) {
            val t = queue[i]
            if (t.source == "spotify" || t.source == "youtube") return t
        }
        return radioSeed
    }

    private fun step(direction: Int): Int {
        // A shuffle lays the queue out in the order it plays in, so the next song is the next one down.
        return (index + direction + queue.size) % queue.size
    }

    /**
     * In a Spotify song's last half minute, sets the next Spotify song in the Spotify app's own queue, so
     * the app moves on by itself and crossfades as the account's settings say.
     */
    private fun maybeQueue() {
        if (!playing || loading || current?.source != "spotify" || queuedNext >= 0 || queuePending) return
        if (repeat == 2 || queue.size < 2 || duration <= 0 || duration - position > 30000 ||
            duration - position < FADE + 2000
        ) {
            return
        }
        if (index + 1 >= queue.size && repeat != 1) return
        val next = upcoming()
        val to = queue[next]
        if (to.source != "spotify") return
        queuePending = true
        val token = generation
        if (!viaRemote) {
            queuePending = false
            queuedNext = -2
            return
        }
        SpotifyRemote.queue(to.id) { queued ->
            queuePending = false
            if (token == generation && queued && upcoming == next) {
                queuedNext = next
            } else if (token == generation && !queued) {
                queuedNext = -2
            }
        }
    }

    /** The Spotify app moved on to the song Sonora set next: follow it without sending a play. */
    private fun advanced() {
        remember()
        index = queuedNext
        queuedNext = -1
        upcoming = -1
        generation++
        val now = queue[index]
        current = now
        position = 0
        duration = now.duration
        playing = true
        loading = false
        Library(this).record(now)
        WriteBack.started(this, now)
        Scrobbler.began(this, now, 0)
        updateMetadata()
        publish(0)
        // The status pull that started before this change belongs to the old generation; ask again.
        statusPending = false
    }

    /**
     * In a YouTube song's last seconds, starts the next one so the two overlap: a YouTube song crossfades in
     * Sonora's player, and a Spotify song starts under the YouTube song as it fades out. A Spotify song is not
     * faded into a YouTube one: the YouTube player takes audio focus as it starts, which stops the Spotify app.
     */
    private fun maybeFade() {
        if (!playing || loading || current == null || repeat == 2 || queue.size < 2 || player == null) return
        if (!pagePlays || !videoWanted()) return
        if (duration < FADE * 2 || duration - position > FADE || duration - position < 800) return
        if (index + 1 >= queue.size && repeat != 1) return
        val next = upcoming()
        val to = queue[next]
        // Only YouTube fades into YouTube. A Spotify song waits for the YouTube song to end: starting the Spotify
        // app takes a few seconds, and fading out over them cut the YouTube song short.
        if (to.source != "youtube") return
        remember()
        val token = ++generation
        index = next
        current = to
        position = 0
        duration = to.duration
        upcoming = -1
        readyChecked = SystemClock.elapsedRealtime() - READY_EVERY + 5000
        Library(this).record(to)
        WriteBack.started(this, to)
        Scrobbler.began(this, to, 0)
        playing = true
        loading = false
        audio.abandonAudioFocusRequest(focus)
        video("crossfade", FADE)
        updateMetadata()
        publish(0)
    }

    private val resumeSoon = Runnable {
        if (resumeOnFocus) {
            resumeOnFocus = false
            resume()
        }
    }

    /** `held` keeps the audio focus and the notification, for a pause that another app's short sound asked for. */
    private fun pause(held: Boolean = false) {
        resumeOnFocus = false
        interruptedAt = 0
        savePlace()
        if (skipping) {
            main.removeCallbacks(settle)
            skipping = false
            playing = false
            loading = false
            releaseWake()
            publish(0)
            return
        }
        if (current != null && pagePlays) {
            video("pause")
            main.removeCallbacks(parkLater)
            main.postDelayed(parkLater, PARK_AFTER)
            playing = false
            loading = false
            releaseWake()
            publish(0)
            return
        }
        if (loading) {
            generation++
            dropAhead()
            releaseMedia()
        }
        streamed?.pause()
        try {
            media?.pause()
        } catch (ignored: IllegalStateException) {
        }
        // The pause key reaches the app on this phone when its App Remote is not there to ask.
        if (current?.source == "spotify" && !(viaRemote && SpotifyRemote.pause())) {
            wakeSpotify(KeyEvent.KEYCODE_MEDIA_PAUSE)
        }
        playing = false
        loading = false
        releaseWake()
        if (!held) audio.abandonAudioFocusRequest(focus)
        publish(0)
        if (foreground && !held) {
            stopForeground(STOP_FOREGROUND_DETACH)
            foreground = false
        }
    }

    private fun resume() {
        yielded = false
        interruptedAt = 0
        main.removeCallbacks(parkLater)
        val now = current ?: return
        if (skipping) {
            playCurrent()
            return
        }
        if (pagePlays) {
            // A stopped video starts again at the place it was stopped.
            if (parked >= 0) {
                startAt = parked
                parked = -1
                playCurrent()
            } else {
                video("resume")
            }
            return
        }
        ensureForeground()
        if (now.source == "spotify") {
            acquireWake()
            if (position <= 0) {
                // A song the app no longer holds starts again where it was.
                playCurrent()
            } else if (SpotifyRemote.ready()) {
                // The song is played again from its place: the app may have moved on to something else meanwhile.
                val token = generation
                loading = true
                val at = position
                remoteAsking = true
                SpotifyRemote.play(now.id, at) { took ->
                    if (token != generation) return@play
                    remoteAsking = false
                    if (took) {
                        viaRemote = true
                        remoteSeen = false
                        remoteUri = current!!.id
                    } else {
                        startAt = at
                        playCurrent()
                    }
                }
            } else {
                // An app that has let our song go (it was closed, or played something else) gets it again from its
                // place.
                startAt = position
                playCurrent()
            }
            publish(0)
            return
        }
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            fail("audio_focus")
            return
        }
        acquireWake()
        // A fetched song's sound that was let go starts again where it was.
        val again = (now.source == "youtube" || now.source == "deezer") && position > 0 &&
            (duration <= 0 || position < duration - 1000)
        val stream = streamed
        val sound = media
        if (stream != null) {
            if (duration > 0 && position >= duration) stream.seek(0)
            stream.play()
            playing = true
        } else if (sound != null) {
            try {
                if (position >= duration) sound.seekTo(0)
                sound.start()
                playing = true
            } catch (e: IllegalStateException) {
                if (again) startAt = position
                playCurrent()
            }
        } else {
            if (again) startAt = position
            playCurrent()
        }
        publish(0)
    }

    private fun seekTo(value: Long) {
        val now = current
        if (now == null || loading) return
        var p = max(0, value)
        if (duration > 0) p = min(duration, p)
        position = p
        Scrobbler.moved(this, p)
        if (pagePlays) {
            if (parked >= 0) parked = p else video("seek")
            publish(0)
            return
        }
        val stream = streamed
        val sound = media
        if (now.source == "spotify") {
            if (viaRemote && SpotifyRemote.seek(p)) {
                remotePosition = p
                remoteAt = SystemClock.elapsedRealtime()
            }
        } else if (stream != null) {
            stream.seek(p)
        } else if (sound != null) {
            try {
                sound.seekTo(p, MediaPlayer.SEEK_CLOSEST)
            } catch (ignored: IllegalStateException) {
            }
        }
        publish(0)
    }

    private fun fail(reason: String) {
        Log.w("Sonora", "fail $reason")
        val now = current
        SyncDiagnostics.record(this, "playback", if (now == null) "none" else now.source, reason, -1, "play")
        generation++
        playing = false
        loading = false
        dropAhead()
        releaseMedia()
        releaseWake()
        audio.abandonAudioFocusRequest(focus)
        video("close")
        publish(if (reason.endsWith("spotify_app_offline")) R.string.spotify_open_app else R.string.playback_error)
        if (foreground) {
            stopForeground(STOP_FOREGROUND_DETACH)
            foreground = false
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if ((playing || loading) && current != null) acquireWake()
            // Similar songs are looked up while the queue's last song plays, so they are ready when it ends.
            if (radioSeed != null && !radioPending && radioFails < 3 && radioStaged.isEmpty() && (playing || loading) &&
                ++endChecks % 4 == 0 && blendSeeds.let { it == null || blendAt < it.size } && runsLow()
            ) {
                extendRadio(null, null)
            }
            val sound = media
            if (sound != null && playing) {
                try {
                    position = sound.currentPosition.toLong()
                } catch (ignored: IllegalStateException) {
                }
            }
            val stream = streamed
            if (stream != null && playing) position = stream.position()
            val tickNow = SystemClock.elapsedRealtime()
            if ((playing || loading) && tickNow - savedAt > 10000) savePlace()
            if (viaRemote && playing && current?.source == "spotify") {
                position = min(if (duration > 0) duration else Long.MAX_VALUE, remotePosition + tickNow - remoteAt)
            }
            Scrobbler.tick(this@PlaybackService, current, playing && !loading && !skipping, position, duration)
            skipSections()
            maybeQueue()
            maybeFade()
            maybeAhead()
            // While nothing plays, every change goes out through publish(), so the tick tells no one anything and
            // slows down. While a song plays, the system's media controls run the clock themselves and hear of it now
            // and then.
            if (playing || loading || skipping) {
                if (tickNow - sessionAt >= 5000) {
                    sessionAt = tickNow
                    updateSession()
                }
                if (watched) sendBroadcast(Intent(UPDATE).setPackage(packageName))
                if (lit) SonoraWidget.update(this@PlaybackService)
            }
            if (!idleOutOfSight()) {
                stillSince = 0
            } else if (stillSince == 0L) {
                stillSince = tickNow
            }
            if (closes(stillSince > 0, stillSince, tickNow)) {
                // The clock goes on ticking: a service something still holds is not ended by this, and onDestroy
                // takes the tick away when it is.
                stillSince = 0
                close("paused and out of sight for " + CLOSE_AFTER / 60000 + " minutes")
            }
            main.postDelayed(this, if (playing || loading || skipping) 500L else 3000L)
        }
    }
    private var statusAsked = 0L
    private var sessionAt = 0L

    // ---- SponsorBlock ----------------------------------------------------------------------------

    /** The YouTube song whose marked sections are known or asked for, and those sections once they are known. */
    private var skipFor: String? = null
    private var skipSections: List<SponsorBlock.Section>? = null

    /** The section last skipped and when: a skip is tried once, until playback has left the section. */
    private var skipped = -1
    private var skippedAt = 0L

    /** Seeks over the sections SponsorBlock marks in a YouTube song. The lookup never holds playback up. */
    private fun skipSections() {
        val now = current
        if (now == null || now.source != "youtube" || !SponsorBlock.on(this)) {
            skipFor = null
            skipSections = null
            skipped = -1
            return
        }
        if (now.id != skipFor) {
            val video = now.id
            skipFor = video
            skipSections = null
            skipped = -1
            SponsorBlock.find(video) { id, found ->
                main.post {
                    if (id == skipFor) {
                        skipSections = found
                        if (!found.isEmpty()) Log.i("Sonora", "sponsorblock marks " + found.size + " in " + id)
                    }
                }
            }
        }
        val sections = skipSections
        if (sections == null || !playing || loading || skipping || duration <= 0) return
        var at = -1
        for (i in sections.indices) {
            val s = sections[i]
            if (s.fits(duration) && position >= s.start && position < s.end) {
                at = i
                break
            }
        }
        if (at < 0) {
            skipped = -1
            return
        }
        val clock = SystemClock.elapsedRealtime()
        if (at == skipped && clock - skippedAt < 5000) return
        // Sections that touch are passed in one go, but only those marked on this recording.
        var end = sections[at].end
        for (i in at + 1 until sections.size) {
            val s = sections[i]
            if (s.start > end) break
            if (s.fits(duration)) end = max(end, s.end)
        }
        end = min(end, duration)
        if (end <= position) return
        skipped = at
        skippedAt = clock
        Log.i("Sonora", "sponsorblock skips $position to $end of $duration")
        // A section that runs to the end of the song ends it, as the song's own end does.
        if (end >= duration - 1000) {
            if (!join()) ended()
        } else {
            seekTo(end)
        }
    }

    /**
     * Where the music starts when a skipped section opens the song, so that previous goes back a song right after
     * that skip and does not start the song over for ever.
     */
    private fun leadIn(): Long {
        val sections = skipSections
        val now = current
        if (sections == null || now == null || now.id != skipFor || duration <= 0) return 0
        var end = -1L
        for (s in sections) {
            if (!s.fits(duration)) continue
            if (s.start > (if (end < 0) SponsorBlock.OPENING else end)) break
            end = max(end, s.end)
        }
        return if (end < 0) 0 else min(end, duration)
    }

    // ---- A paused YouTube song lets the sound go -------------------------------------------------

    /**
     * Where a stopped YouTube song was, or -1. A paused video keeps the phone's audio output running (and the
     * battery with it), and other apps' sound cannot be told apart from it, so a while into a pause it stops.
     */
    private var parked = -1L

    private fun park() {
        if (current == null || !pagePlays || playing || parked >= 0) return
        parked = max(0, position)
        video("park")
        Log.i("Sonora", "parked at $parked")
    }

    private val parkLater = Runnable { park() }

    // ---- Another app's sound ----------------------------------------------------------------------

    /** When another app's sound stopped Sonora's song; 0 when Sonora was not stopped that way. */
    private var interruptedAt = 0L
    private var quietSince = 0L

    /** Another app took the sound: once it has been quiet a moment, the song goes on where it stopped. */
    private fun interrupted() {
        Log.i("Sonora", "interrupted by another app")
        interruptedAt = SystemClock.elapsedRealtime()
        quietSince = 0
        main.removeCallbacks(watchQuiet)
        main.postDelayed(watchQuiet, 2000)
    }

    private val watchQuiet = object : Runnable {
        override fun run() {
            if (interruptedAt == 0L || current == null || playing || loading) return
            val now = SystemClock.elapsedRealtime()
            if (now - interruptedAt > INTERRUPT_WINDOW) {
                interruptedAt = 0
                return
            }
            if (audio.isMusicActive || audio.mode != AudioManager.MODE_NORMAL) {
                quietSince = 0
            } else if (quietSince == 0L) {
                quietSince = now
            } else if (now - quietSince >= QUIET) {
                Log.i("Sonora", "other app quiet, resuming")
                resume()
                return
            }
            main.postDelayed(this, 1000)
        }
    }
    private var likes: Library? = null

    private fun likes(): Library = likes ?: Library(this).also { likes = it }

    /** The cover of the song playing, for a car and the lock screen, and the song it belongs to. */
    private var cover: Bitmap? = null
    private var coverOf = ""

    private fun updateMetadata() {
        val song = current ?: return
        val key = song.key()
        if (key != coverOf) {
            // The cover is read behind, and the song is told again once it is there.
            coverOf = key
            cover = null
            val reader = Thread({
                val found = Artwork.bitmap(this, song) ?: return@Thread
                val side = max(found.width, found.height)
                val sized = if (side > 512) {
                    Bitmap.createScaledBitmap(found, found.width * 512 / side, found.height * 512 / side, true)
                } else {
                    found
                }
                main.post {
                    if (key == coverOf && current != null) {
                        cover = sized
                        updateMetadata()
                    }
                }
            }, "cover")
            reader.isDaemon = true
            reader.start()
        }
        val data = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, song.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, song.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, song.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
        if (cover != null) data.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover)
        val artwork = song.artwork
        if (artwork != null && artwork.startsWith("http")) {
            data.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, artwork)
            data.putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, artwork)
        }
        session.setMetadata(data.build())
    }

    /**
     * What the media session and the notification last showed. The system moves a playing song's time on by
     * itself, so the progress Sonora reports every second only reaches them when something else changes.
     */
    private var sessionState = -1
    private var sessionShownAt = 0L
    private var sessionPosition = 0L
    private var notified = ""
    private var sessionKeys = ""

    private fun updateSession() {
        val state = if (loading) {
            PlaybackState.STATE_BUFFERING
        } else if (playing) {
            PlaybackState.STATE_PLAYING
        } else {
            PlaybackState.STATE_PAUSED
        }
        val now = SystemClock.elapsedRealtime()
        val expected = sessionPosition + (if (sessionState == PlaybackState.STATE_PLAYING) now - sessionShownAt else 0L)
        val song = current
        val liked = song != null && likes().favorite(song)
        val keys = "$shuffle|$repeat|$liked"
        if (state == sessionState && abs(position - expected) < 1500 && keys == sessionKeys) return
        sessionState = state
        sessionShownAt = now
        sessionPosition = position
        sessionKeys = keys
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP or PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or
            PlaybackState.ACTION_PLAY_FROM_SEARCH or PlaybackState.ACTION_SKIP_TO_QUEUE_ITEM
        session.setPlaybackState(
            PlaybackState.Builder().setActions(actions).setState(state, position, if (playing) 1f else 0f, now)
                .setActiveQueueItemId(index.toLong())
                .addCustomAction(
                    PlaybackState.CustomAction.Builder(
                        "shuffle",
                        getString(R.string.shuffle),
                        if (shuffle) R.drawable.auto_shuffle_on else R.drawable.up_shuffle,
                    ).build(),
                )
                .addCustomAction(
                    PlaybackState.CustomAction.Builder(
                        "like",
                        getString(if (liked) R.string.unfavorite else R.string.favorite),
                        if (liked) R.drawable.up_heart_filled else R.drawable.up_heart,
                    ).build(),
                )
                .addCustomAction(
                    PlaybackState.CustomAction.Builder(
                        "repeat",
                        getString(R.string.repeat),
                        if (repeat == 2) {
                            R.drawable.up_repeat_one
                        } else if (repeat == 1) {
                            R.drawable.auto_repeat_on
                        } else {
                            R.drawable.up_repeat
                        },
                    ).build(),
                )
                .build(),
        )
    }

    /** The queue a car lists, told again only when its songs or the place in it changed. */
    private var queueShown = ""

    private fun updateQueue() {
        val mark = StringBuilder().append(queue.size).append('@').append(index)
        if (!queue.isEmpty()) mark.append(queue[0].key()).append(queue[queue.size - 1].key())
        if (mark.toString() == queueShown) return
        val moved = !queueShown.isEmpty()
        queueShown = mark.toString()
        // The place alone changing only needs the state told again, which the caller does.
        val from = max(0, index - 20)
        val to = min(queue.size, index + 80)
        val items = ArrayList<MediaSession.QueueItem>()
        for (i in from until to) {
            val t = queue[i]
            val d = MediaDescription.Builder().setMediaId(t.key()).setTitle(t.title).setSubtitle(t.artist)
            val artwork = t.artwork
            if (artwork != null && artwork.startsWith("http")) d.setIconUri(Uri.parse(artwork))
            items.add(MediaSession.QueueItem(d.build(), i.toLong()))
        }
        session.setQueue(items)
        session.setQueueTitle(getString(R.string.queue))
        if (moved) sessionState = -1
    }

    private fun publish(error: Int) {
        updateQueue()
        updateSession()
        val now = current
        val shown = (if (now == null) "" else now.key() + "|" + now.title + "|" + now.artist) + "|" +
            (playing || loading)
        if (shown != notified) {
            notified = shown
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification())
        }
        sendBroadcast(Intent(UPDATE).setPackage(packageName).putExtra("error", error))
        SonoraWidget.update(this)
    }

    private fun action(name: String, code: Int): PendingIntent =
        PendingIntent.getService(
            this,
            code,
            Intent(this, PlaybackService::class.java).setAction(name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun notification(): Notification {
        val content = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val now = current
        val sounding = playing || loading
        return Notification.Builder(this, "playback").setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (now == null) getString(R.string.app_name) else now.title)
            .setContentText(if (now == null) "" else now.artist)
            .setContentIntent(content).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(sounding)
            .setDeleteIntent(action("stop", 5))
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_previous,
                    getString(R.string.previous),
                    action("previous", 1),
                ).build(),
            )
            .addAction(
                Notification.Action.Builder(
                    if (sounding) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    getString(if (sounding) R.string.pause else R.string.play),
                    action("toggle", 2),
                ).build(),
            )
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_next,
                    getString(R.string.next),
                    action("next", 3),
                ).build(),
            )
            .setStyle(
                Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2),
            )
            .build()
    }

    override fun onDestroy() {
        sleepAt = 0
        main.removeCallbacks(sleeper)
        Scrobbler.ended(this)
        if (forgotten) forget() else savePlace()
        video("destroy")
        generation++
        main.removeCallbacksAndMessages(null)
        dropAhead()
        releaseMedia()
        DeezerAudio.sweep(this)
        Tuning.release()
        releaseWake()
        audio.abandonAudioFocusRequest(focus)
        unregisterReceiver(unplugged)
        unregisterReceiver(screen)
        SpotifyRemote.listen(null)
        SpotifyRemote.disconnect()
        session.isActive = false
        session.release()
        playing = false
        loading = false
        active = null
        current = null
        position = 0
        duration = 0
        stopForeground(STOP_FOREGROUND_REMOVE)
        sendBroadcast(Intent(UPDATE).setPackage(packageName))
        SonoraWidget.refresh(this)
        super.onDestroy()
    }

    /** The session a car steers. The car's own service binds here, which keeps this one alive while it is. */
    fun token(): MediaSession.Token = session.sessionToken

    private val held: IBinder = Binder()

    override fun onBind(intent: Intent?): IBinder {
        carBound = true
        return held
    }

    // Android calls onBind once for the car's service and hands the same binder out after that, so a car that
    // comes back is only heard of through onRebind, which it calls when onUnbind answered true.
    override fun onUnbind(intent: Intent?): Boolean {
        carBound = false
        return true
    }

    override fun onRebind(intent: Intent?) {
        carBound = true
    }

    /**
     * Swiping Sonora away from the recent apps stops what plays and closes the player, and nothing of it is kept:
     * Sonora opens the next time with no song waiting.
     */
    override fun onTaskRemoved(root: Intent?) {
        super.onTaskRemoved(root)
        // The car shows and steers the player by itself, with no window of Sonora's: it keeps it.
        if (carBound) return
        main.removeCallbacks(resumeSoon)
        resumeOnFocus = false
        interruptedAt = 0
        if (playing || loading || skipping) pause()
        // At once, and written through: Android often ends the app right after this, before onDestroy.
        forgotten = true
        forget()
        close("swiped away")
    }

    /** Set when Sonora was swiped away: the player then ends without keeping the song, its place and the queue. */
    private var forgotten = false

    private fun forget() {
        getSharedPreferences("playback", 0).edit().clear().commit()
        getSharedPreferences("playback_queue", 0).edit().clear().commit()
        placeStamp = ""
    }

    /** Android asks for memory back: what a paused player can do without is let go. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // The window going out of sight is not a want of memory; the window lets its own pictures go then.
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            return
        }
        Artwork.trim()
        if (!playing && !loading && !skipping) {
            dropAhead()
            park()
            Log.i("Sonora", "memory let go at trim level $level")
        }
    }

    companion object {
        const val UPDATE = "org.sonora.personal.UPDATE"
        private const val NOTIFICATION = 20

        @JvmField
        @Volatile
        var active: PlaybackService? = null

        @JvmField
        @Volatile
        var current: Track? = null

        @JvmField
        @Volatile
        var playing = false

        @JvmField
        @Volatile
        var loading = false

        @JvmField
        @Volatile
        var shuffle = false

        /** Whether what plays of a Deezer or Apple Music song is the 30-second preview rather than the song. */
        @JvmField
        @Volatile
        var preview = false

        @JvmField
        @Volatile
        var repeat = 0
        private var pending: List<Track>? = null

        @JvmField
        @Volatile
        var position = 0L

        @JvmField
        @Volatile
        var duration = 0L

        /** The player page for Sonora's window to show while a YouTube song plays, or null. */
        @JvmStatic
        fun playerView(): View? {
            val service = active
            val page = service?.player
            return if (service == null || page == null || !page.showing()) null else page.view()
        }

        /** Sonora's window tells the page whether it is on screen. */
        @JvmStatic
        fun playerAway(away: Boolean) {
            active?.player?.away(away)
        }

        /** Sonora's window tells the page whether its picture is on screen. */
        @JvmStatic
        fun playerSeen(seen: Boolean) {
            active?.player?.seen(seen)
        }

        @JvmStatic
        fun videoState(generation: Int, state: Int, position: Long, duration: Long) {
            val service = active
            val now = current
            if (service == null || generation != service.generation || now == null || !service.pagePlays) return
            if (service.parked >= 0) return // A stopped video reports its start, not the place Sonora keeps.
            if (state == 0) {
                Log.i("Sonora", "ended youtube " + now.id)
                service.ended()
                return
            }
            // A video YouTube will not play here is passed over, as long as songs after it still play.
            if (state == -2) {
                Log.w("Sonora", "unplayable " + service.unplayable)
                if (service.unplayable++ < 3 && service.queue.size > 1) {
                    service.index = service.upcoming()
                    service.playCurrent()
                } else {
                    service.fail("youtube_embed")
                }
                return
            }
            if (state < 0) return // YouTube's -1 is a normal unstarted state, not a playback error.
            var at = position
            if (state == 1) {
                service.unplayable = 0
                if (service.seekOnStart > 0) {
                    at = service.seekOnStart
                    service.seekOnStart = 0
                    PlaybackService.position = at
                    service.video("seek")
                }
            }
            PlaybackService.position = max(0, at)
            PlaybackService.duration = max(0, duration)
            playing = state == 1
            loading = state == 3
            service.updateMetadata()
            service.publish(0)
        }

        @JvmStatic
        fun videoGone(generation: Int, wanted: Boolean) {
            val service = active
            if (service == null || generation != service.generation || current == null || !service.pagePlays) return
            if (service.parked >= 0) return // A parked song already starts on a fresh page when resumed.
            val at = max(0, if (service.seekOnStart > 0) service.seekOnStart else position)
            val now = SystemClock.elapsedRealtime()
            // A page that dies again at once is not made a third time in a row.
            val again = now - service.goneAt < 10000
            service.goneAt = now
            if ((wanted || playing || loading) && !again) {
                service.startAt = at
                service.playCurrent()
            } else {
                playing = false
                loading = false
                service.parked = at
                service.publish(0)
            }
        }

        /** Another app's sound paused the YouTube song: Sonora waits for it to end, then goes on. */
        @JvmStatic
        fun videoInterrupted(generation: Int) {
            val service = active
            if (service == null || generation != service.generation || current == null || !service.pagePlays) return
            playing = false
            loading = false
            service.savePlace()
            service.park()
            service.interrupted()
            service.publish(0)
        }

        @JvmStatic
        fun enqueue(context: Context, track: Track) {
            val service = active
            if (service == null) {
                play(context, listOf(track), 0)
                return
            }
            service.queue.add(track)
            service.publish(0)
        }

        /**
         * Songs overlap this long when one side of the change is YouTube, as the Spotify account's own crossfade
         * does.
         */
        private const val FADE = 6000L

        /**
         * Songs of the phone's own that were removed, named by `gone`, leave the queue: one of them that is playing
         * gives way to the song after it, and stops when it was the only one.
         */
        @JvmStatic
        fun forget(gone: Set<String>) {
            val service = active
            if (service == null || gone.isEmpty()) return
            service.main.post { service.drop(gone) }
        }

        /** The song last left: what the widget shows with nothing loaded, and what its play button goes on with. */
        @JvmStatic
        fun lastTrack(context: Context): Track? =
            try {
                val kept = context.getSharedPreferences("playback", 0).getString("track", null)
                if (kept == null) null else Track.from(JSONObject(kept))
            } catch (e: Exception) {
                null
            }

        @JvmStatic
        fun lastPosition(context: Context): Long = context.getSharedPreferences("playback", 0).getLong("position", 0)

        @JvmStatic
        fun lastDuration(context: Context): Long = context.getSharedPreferences("playback", 0).getLong("duration", 0)

        /**
         * Whether Sonora's window is on screen: with nobody looking, the half-second tick keeps its time but tells
         * neither the window nor the home screen widget. (Whether the screen is on is kept by the service itself.)
         */
        @JvmField
        @Volatile
        var watched = false

        /**
         * As other players do, a song left paused with Sonora out of sight this long closes the player: the
         * notification goes, the player and its memory are let go, and Android may end the app. Where the song stood is
         * kept, so play in the window, the widget or the car goes on from there.
         */
        const val CLOSE_AFTER = 30 * 60 * 1000L

        @JvmStatic
        fun closes(still: Boolean, since: Long, now: Long): Boolean = still && since > 0 && now - since >= CLOSE_AFTER

        @JvmStatic
        fun play(context: Context, tracks: List<Track>, index: Int) {
            // Large libraries exceed the Binder transaction limit as an Intent extra; hand the queue over in memory.
            synchronized(PlaybackService::class.java) { pending = ArrayList(tracks) }
            val i = Intent(context, PlaybackService::class.java).setAction("queue").putExtra("index", index)
            context.startForegroundService(i)
        }

        /**
         * As the desktop plays a song picked on its own: the song, then its provider's station after it, without
         * end.
         */
        @JvmStatic
        fun radio(context: Context, seed: Track, fallback: List<Track>) {
            synchronized(PlaybackService::class.java) {
                pending = ArrayList(listOf(seed))
                radioFallback = ArrayList(fallback)
            }
            context.startForegroundService(
                Intent(context, PlaybackService::class.java).setAction("queue").putExtra("index", 0)
                    .putExtra("radio", true),
            )
        }

        @JvmStatic
        fun command(context: Context, action: String?) {
            if (active != null) {
                context.startService(Intent(context, PlaybackService::class.java).setAction(action))
            } else if ("toggle" == action) {
                // Play with nothing loaded starts the songs played last, as the widget does.
                context.startForegroundService(Intent(context, PlaybackService::class.java).setAction("toggle"))
            }
        }

        /** When the sleep timer pauses the song, in elapsed real time, or 0 with no timer set. */
        @JvmField
        var sleepAt = 0L

        /** Pauses the song after this many minutes; 0 clears the timer. */
        @JvmStatic
        fun sleep(minutes: Int) {
            val service = active ?: return
            service.main.post {
                service.main.removeCallbacks(service.sleeper)
                sleepAt = if (minutes > 0) SystemClock.elapsedRealtime() + minutes * 60000L else 0L
                if (minutes > 0) service.main.postDelayed(service.sleeper, minutes * 60000L)
            }
        }

        @JvmStatic
        fun queue(): MutableList<Track> {
            val service = active
            return if (service == null) ArrayList() else ArrayList(service.queue)
        }

        /** Where the song playing stands in the queue, or -1 with nothing loaded. */
        @JvmStatic
        fun index(): Int {
            val service = active
            return if (service == null || current == null) -1 else service.index
        }

        /** Where in the queue the songs played before this one are, earliest first: the queue's history. */
        @JvmStatic
        fun played(): MutableList<Int> {
            val service = active
            val out = ArrayList<Int>()
            if (service == null) return out
            for (at in service.back) if (at >= 0 && at < service.queue.size) out.add(0, at)
            return out
        }

        @JvmStatic
        fun seek(value: Long) {
            // The service is looked up again when the seek runs, as it is when it is asked for.
            val service = active
            if (service != null) service.main.post { active!!.seekTo(value) }
        }

        /** The picture was turned on or off: the YouTube song goes on where it is, in the page or as sound only. */
        @JvmStatic
        fun videoMode() {
            val service = active
            if (service == null || current?.source != "youtube" || service.skipping) return
            service.pageFor = null
            if (service.pagePlays == service.videoWanted()) return
            if (playing || loading) {
                service.startAt = max(0, if (service.seekOnStart > 0) service.seekOnStart else position)
                service.playCurrent()
            } else if (service.pagePlays) {
                service.park() // Resumed, it starts in the other way from where it stopped.
            } else {
                service.dropAhead()
                service.releaseMedia()
            }
        }

        /**
         * How long before a song's end the next one is fetched and lined up behind it, as the desktop's engine
         * does.
         */
        private const val AHEAD = 25000L

        /** Whether a song's file is open in a player just now: the one loaded, or the one lined up behind it. */
        @JvmStatic
        fun holding(track: Track): Boolean {
            val service = active ?: return false
            val key = track.key()
            return (service.media != null && current?.key() == key) || key == service.aheadKey
        }

        /**
         * Set once a Spotify song was handed to the computer, until this phone is asked to play again. The Spotify app
         * follows the account wherever it plays, so without this the phone would show the computer's playback as its
         * own, and its pause and resume would act on the computer.
         */
        @JvmField
        @Volatile
        var yielded = false

        /**
         * A press of next or previous shows the new song at once and silences the old one, but starts the song only
         * when the presses stop, so a run of presses sends no play for the songs passed over.
         */
        private const val SKIP_SETTLE = 600L

        private var radioFallback: List<Track>? = null

        /** How few songs may be left to play before more similar songs are asked for, as on the computer. */
        private const val LOOKAHEAD = 10

        /** How many of a list's songs seed one stretch of its blended station, and how many seed it in all. */
        private const val BLEND_WIDTH = 3
        private const val BLEND_SEEDS = 24

        /**
         * The YouTube Music song a station of `from` runs on: the song itself, or its like there when it is from
         * elsewhere, as Spotify gives an app of the user's own no station and a file has none. A file with no artist
         * named is not looked for. Off the main thread.
         */
        @Throws(Exception::class)
        private fun tubeId(from: Track): String? {
            if (from.source == "youtube") return from.id
            val who = from.artist.trim { it <= ' ' }
            if (from.title.trim { it <= ' ' }.isEmpty() || who.isEmpty() || who.startsWith("<")) return null
            for (t in YouTubeSearch.search(from.title.trim { it <= ' ' } + " " + who)) {
                if (t.source == "youtube") return t.id
            }
            return null
        }

        /** One stretch of the station of the YouTube Music song `id`; `more` takes its continuation. */
        @Throws(Exception::class)
        private fun station(id: String, continuation: String?, more: Array<String?>?): MutableList<Track> {
            val data = JSONObject().put("id", id)
            if (continuation != null) data.put("continuation", continuation)
            val session = YouTubeAccount.live
            if (session != 0L) data.put("session", session)
            val r = try {
                NativeBridge.INSTANCE.call("yt_radio", data)
            } catch (e: Exception) {
                if (session == 0L) throw e
                data.remove("session")
                NativeBridge.INSTANCE.call("yt_radio", data)
            }
            if (more != null) more[0] = if (r.isNull("continuation")) null else r.optString("continuation", null)
            return YouTubeAccount.tracks(r.getJSONArray("tracks"))
        }

        /** Deals the songs of `lanes` out in turn, first of each, then second of each, each song once. */
        private fun deal(lanes: List<List<Track>>): MutableList<Track> {
            val dealt = ArrayList<Track>()
            val seen = HashSet<String>()
            var i = 0
            while (true) {
                var any = false
                for (lane in lanes) {
                    if (i < lane.size) {
                        any = true
                        val t = lane[i]
                        if (seen.add(t.key())) dealt.add(t)
                    }
                }
                if (!any) return dealt
                i++
            }
        }

        private const val READY_EVERY = 20000L

        /**
         * An announcement often comes in two parts a moment apart: the song waits this long before it goes on, so it
         * does not start between them only to stop again.
         */
        private const val RESUME_AFTER = 900L

        private const val PARK_AFTER = 20000L

        private const val INTERRUPT_WINDOW = 30 * 60 * 1000L
        private const val QUIET = 2500L
    }
}
