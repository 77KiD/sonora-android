package org.sonora.personal

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import android.util.Log
import android.util.LruCache
import android.view.View
import android.widget.RemoteViews
import org.json.JSONArray
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/** Home screen player: the song playing now, its controls, and the songs played before it. */
class SonoraWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager?, ids: IntArray?) {
        placed = null
        refresh(context)
    }

    override fun onDeleted(context: Context?, ids: IntArray?) {
        placed = null
    }

    override fun onEnabled(context: Context?) {
        placed = null
    }

    override fun onDisabled(context: Context?) {
        placed = null
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager?, id: Int, options: Bundle?) {
        refresh(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (FAVORITE == intent.action) {
            val library = Library(context)
            val track = shown(context, library.history("all"))
            if (track != null) library.toggleFavorite(track)
            refresh(context)
            return
        }
        super.onReceive(context, intent)
    }

    private fun interface Maker {
        fun make(kind: Int): RemoteViews
    }

    companion object {
        const val FAVORITE = "org.sonora.personal.WIDGET_FAVORITE"
        private const val BASE = 0xFF1A1C20.toInt()
        private val RECENT = intArrayOf(
            R.id.widget_recent_0,
            R.id.widget_recent_1,
            R.id.widget_recent_2,
            R.id.widget_recent_3,
            R.id.widget_recent_4,
        )
        private val worker: ExecutorService = Executors.newSingleThreadExecutor()
        private val ROUNDED = object : LruCache<String, Bitmap>(4096) {
            override fun sizeOf(key: String, b: Bitmap): Int = b.byteCount / 1024
        }

        @Volatile
        private var drawn = ""

        @Volatile
        private var step = -1L

        /** The shade behind each song's cover, worked out once. */
        private val TINTS = LruCache<String, Int>(64)

        /**
         * Redraws when what the widget shows has changed. Time passing alone, in five-second steps, moves only the
         * progress: nothing else is sent to the launcher then, and no picture.
         */
        @JvmStatic
        fun update(context: Context) {
            if (!placed(context)) return
            val track = PlaybackService.current
            var state = if (track == null) {
                "none"
            } else {
                track.key() + "|" + PlaybackService.playing + "|" + PlaybackService.loading + "|" +
                    PlaybackService.duration + "|" + Library(context).favorite(track)
            }
            state += "|" + PlaybackService.shuffle + "|" + PlaybackService.repeat
            val now = PlaybackService.position / 5000
            val app = context.applicationContext
            if (state != drawn) {
                drawn = state
                step = now
                worker.execute { render(app) }
            } else if (now != step) {
                step = now
                worker.execute { progress(app) }
            }
        }

        @JvmStatic
        fun refresh(context: Context) {
            drawn = ""
            update(context)
        }

        /**
         * Whether any widget is on a home screen, asked of the system once and then kept: the player calls here twice
         * a second while a song plays, and with no widget placed there is nothing to work out or to send.
         */
        @Volatile
        private var placed: Boolean? = null

        private fun placed(context: Context): Boolean {
            var known = placed
            if (known == null) {
                known = try {
                    AppWidgetManager.getInstance(context)
                        .getAppWidgetIds(ComponentName(context, SonoraWidget::class.java)).size > 0
                } catch (e: Exception) {
                    true
                }
                placed = known
            }
            return known
        }

        /** Whether the service a song is from is signed in; the phone's own songs always count. */
        @JvmStatic
        fun signedIn(context: Context, source: String): Boolean = when (source) {
            "spotify" -> SpotifyWeb.ready(context)
            "youtube" -> YouTubeAccount.signedIn(context)
            else -> !MediaServer.`is`(source) || MediaServer.ready(context, source)
        }

        private fun label(source: String): Int = when {
            source == "spotify" -> R.string.spotify
            source == "youtube" -> R.string.youtube
            MediaServer.`is`(source) -> MediaServer.label(source)
            else -> R.string.local
        }

        /** The song playing, or else the one last left, or else the last one played from a service still signed in. */
        private fun shown(context: Context, history: List<Track>): Track? {
            val track = PlaybackService.current
            if (track != null) return track
            val left = PlaybackService.lastTrack(context)
            if (left != null && signedIn(context, left.source)) return left
            for (t in history) {
                if (signedIn(context, t.source)) return t
            }
            return null
        }

        /**
         * The layouts a widget may be shown in, by the room it has: the bar, the bar with shuffle and repeat, and the
         * full player.
         */
        private const val BAR = 0
        private const val WIDE_BAR = 1
        private const val FULL = 2

        private fun kind(options: Bundle): Int {
            val small = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 180) < 140
            return if (!small) {
                FULL
            } else if (options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) >= 300) {
                WIDE_BAR
            } else {
                BAR
            }
        }

        /**
         * The layout for the size the launcher last reported. Every layout at once, by size, is not handed over: the
         * system does not merge a partial update into such a set, and the progress then stands still.
         */
        private fun sized(options: Bundle, maker: Maker): RemoteViews = maker.make(kind(options))

        private fun blank(context: Context, kind: Int): RemoteViews =
            RemoteViews(context.packageName, if (kind == FULL) R.layout.widget_large else R.layout.widget_small)

        /** Only how far the song is: the bar, and the time beside it where it shows. */
        private fun progress(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, SonoraWidget::class.java))
            if (ids.size == 0 || PlaybackService.current == null) return
            val position = PlaybackService.position
            val duration = PlaybackService.duration
            for (id in ids) {
                manager.partiallyUpdateAppWidget(
                    id,
                    sized(manager.getAppWidgetOptions(id)) { kind ->
                        val views = blank(context, kind)
                        views.setProgressBar(
                            R.id.widget_progress,
                            1000,
                            if (duration > 0) min(1000L, position * 1000 / duration).toInt() else 0,
                            false,
                        )
                        if (kind == FULL) views.setTextViewText(R.id.widget_elapsed, time(position))
                        views
                    },
                )
            }
        }

        private fun render(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, SonoraWidget::class.java))
            if (ids.size == 0) return
            val library = Library(context)
            val history = library.history("all")
            val track = shown(context, history)
            val live = PlaybackService.current != null
            val loading = live && PlaybackService.loading
            val playing = live && (PlaybackService.playing || loading)
            // With nothing loaded, the song last left shows how far it got.
            val left = if (live) null else PlaybackService.lastTrack(context)
            val kept = left != null && track != null && left.key() == track.key()
            val keptLength = if (kept) PlaybackService.lastDuration(context) else 0L
            val position = if (live) {
                PlaybackService.position
            } else if (kept) {
                PlaybackService.lastPosition(context)
            } else {
                0L
            }
            val duration = if (live) {
                PlaybackService.duration
            } else if (keptLength > 0) {
                keptLength
            } else if (track == null) {
                0L
            } else {
                track.duration
            }
            if (kept) {
                Log.i(
                    "Sonora",
                    "widget: nothing loaded, shows the song last left at " + time(position) + " of " + time(duration),
                )
            }
            val recent = ArrayList<Track>()
            for (t in history) {
                if (recent.size == RECENT.size) break
                if (signedIn(context, t.source) && (track == null || t.key() != track.key())) recent.add(t)
            }
            val art = if (track == null) null else Artwork.bitmap(context, track)
            val cover = if (track == null || art == null) null else rounded(track.key() + "|cover", art, 240, 36f)
            var color = BASE
            if (track != null && art != null) {
                var known = TINTS.get(track.key())
                if (known == null) {
                    known = tint(art)
                    TINTS.put(track.key(), known)
                }
                color = known
            }
            val shade = color
            val covers = arrayOfNulls<Bitmap>(recent.size)
            for (i in covers.indices) {
                val b = Artwork.bitmap(context, recent[i])
                covers[i] = if (b == null) placeholder() else rounded(recent[i].key() + "|recent", b, 144, 24f)
            }
            val favorite = track != null && library.favorite(track)
            val queue = JSONArray()
            for (t in recent) queue.put(t.json())
            val source = if (track == null) "" else context.getString(label(track.source))
            for (id in ids) {
                manager.updateAppWidget(
                    id,
                    sized(manager.getAppWidgetOptions(id)) { kind ->
                        val small = kind != FULL
                        val views = blank(context, kind)
                        views.setInt(R.id.widget_bg, "setColorFilter", shade)
                        views.setTextViewText(
                            R.id.widget_title,
                            if (track == null) Languages.string(context, R.string.app_name) else track.title,
                        )
                        if (small) {
                            views.setTextViewText(
                                R.id.widget_artist,
                                if (track == null) {
                                    Languages.string(context, R.string.widget_empty)
                                } else {
                                    track.artist + " · " + source
                                },
                            )
                        } else {
                            views.setTextViewText(
                                R.id.widget_artist,
                                if (track == null) Languages.string(context, R.string.widget_empty) else track.artist,
                            )
                            views.setTextViewText(R.id.widget_source, source)
                            views.setViewVisibility(R.id.widget_source, if (track == null) View.GONE else View.VISIBLE)
                        }
                        if (cover != null) {
                            views.setImageViewBitmap(R.id.widget_cover, cover)
                            views.setInt(R.id.widget_cover, "setColorFilter", 0)
                            views.setViewPadding(R.id.widget_cover, 0, 0, 0, 0)
                        } else {
                            views.setImageViewResource(R.id.widget_cover, R.drawable.up_music)
                            views.setInt(R.id.widget_cover, "setColorFilter", 0xFF919191.toInt())
                            val p = if (small) 12 else 26
                            views.setViewPadding(R.id.widget_cover, p, p, p, p)
                        }
                        views.setImageViewResource(R.id.widget_toggle, if (playing) R.drawable.up_pause else R.drawable.up_play)
                        // A song still on its way shows its button dimmed until it sounds.
                        views.setInt(R.id.widget_toggle, "setImageAlpha", if (loading) 90 else 255)
                        views.setContentDescription(
                            R.id.widget_toggle,
                            context.getString(
                                if (loading) {
                                    R.string.loading
                                } else if (playing) {
                                    R.string.pause
                                } else {
                                    R.string.play
                                },
                            ),
                        )
                        views.setProgressBar(
                            R.id.widget_progress,
                            1000,
                            if (duration > 0) min(1000L, position * 1000 / duration).toInt() else 0,
                            false,
                        )
                        views.setOnClickPendingIntent(R.id.widget_previous, service(context, "widget_previous", 1, null))
                        views.setOnClickPendingIntent(R.id.widget_toggle, service(context, "widget_toggle", 2, null))
                        views.setOnClickPendingIntent(R.id.widget_next, service(context, "widget_next", 3, null))
                        // Shuffle and repeat, lit when on; repeat shows which of its two modes.
                        val shown = if (kind != BAR) View.VISIBLE else View.GONE
                        views.setViewVisibility(R.id.widget_shuffle, shown)
                        views.setViewVisibility(R.id.widget_repeat, shown)
                        views.setInt(R.id.widget_shuffle, "setImageAlpha", if (PlaybackService.shuffle) 255 else 110)
                        views.setImageViewResource(
                            R.id.widget_repeat,
                            if (PlaybackService.repeat == 2) R.drawable.up_repeat_one else R.drawable.up_repeat,
                        )
                        views.setInt(R.id.widget_repeat, "setImageAlpha", if (PlaybackService.repeat > 0) 255 else 110)
                        views.setContentDescription(
                            R.id.widget_shuffle,
                            Languages.string(context, R.string.shuffle) + (if (PlaybackService.shuffle) " ✓" else ""),
                        )
                        views.setContentDescription(
                            R.id.widget_repeat,
                            Languages.string(context, R.string.repeat) +
                                (if (PlaybackService.repeat == 2) " 1" else if (PlaybackService.repeat == 1) " ✓" else ""),
                        )
                        views.setOnClickPendingIntent(R.id.widget_shuffle, service(context, "widget_shuffle", 5, null))
                        views.setOnClickPendingIntent(R.id.widget_repeat, service(context, "widget_repeat", 6, null))
                        val open = PendingIntent.getActivity(
                            context,
                            0,
                            Intent(context, MainActivity::class.java),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                        )
                        views.setOnClickPendingIntent(R.id.widget_cover, open)
                        views.setOnClickPendingIntent(R.id.widget_info, open)
                        if (!small) {
                            views.setViewVisibility(
                                R.id.widget_progress_row,
                                if (duration > 0) View.VISIBLE else View.INVISIBLE,
                            )
                            views.setTextViewText(R.id.widget_elapsed, time(position))
                            views.setTextViewText(R.id.widget_total, time(duration))
                            views.setImageViewResource(
                                R.id.widget_favorite,
                                if (favorite) R.drawable.up_heart_filled else R.drawable.up_heart,
                            )
                            views.setOnClickPendingIntent(
                                R.id.widget_favorite,
                                PendingIntent.getBroadcast(
                                    context,
                                    4,
                                    Intent(context, SonoraWidget::class.java).setAction(FAVORITE),
                                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                                ),
                            )
                            for (i in RECENT.indices) {
                                if (i < covers.size) {
                                    views.setViewVisibility(RECENT[i], View.VISIBLE)
                                    views.setImageViewBitmap(RECENT[i], covers[i])
                                    views.setContentDescription(RECENT[i], recent[i].title)
                                    views.setOnClickPendingIntent(
                                        RECENT[i],
                                        service(
                                            context,
                                            "widget_recent",
                                            10 + i,
                                            Intent().putExtra("tracks", queue.toString()).putExtra("index", i),
                                        ),
                                    )
                                } else {
                                    views.setViewVisibility(RECENT[i], View.INVISIBLE)
                                }
                            }
                        }
                        views
                    },
                )
            }
        }

        private fun service(context: Context, action: String, code: Int, extras: Intent?): PendingIntent {
            val intent = Intent(context, PlaybackService::class.java).setAction(action)
            if (extras != null) intent.putExtras(extras)
            return PendingIntent.getForegroundService(
                context,
                code,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun time(ms: Long): String {
            val s = max(0L, ms / 1000)
            return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
        }

        /** A square, centre-cropped copy with round corners, small enough for the launcher. */
        private fun rounded(key: String, source: Bitmap, size: Int, radius: Float): Bitmap {
            val cached = ROUNDED.get(key)
            if (cached != null) return cached
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val scale = size.toFloat() / min(source.width, source.height)
            val matrix = Matrix()
            matrix.setScale(scale, scale)
            matrix.postTranslate((size - source.width * scale) / 2f, (size - source.height * scale) / 2f)
            shader.setLocalMatrix(matrix)
            paint.shader = shader
            Canvas(out).drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), radius, radius, paint)
            ROUNDED.put(key, out)
            return out
        }

        private fun placeholder(): Bitmap {
            val cached = ROUNDED.get("placeholder")
            if (cached != null) return cached
            val out = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = 0x26FFFFFF
            Canvas(out).drawRoundRect(0f, 0f, 144f, 144f, 24f, 24f, paint)
            ROUNDED.put("placeholder", out)
            return out
        }

        /** A dark shade of the cover's average colour, so white text stays readable on it. */
        private fun tint(art: Bitmap): Int {
            val tiny = Bitmap.createScaledBitmap(art, 12, 12, true)
            var r = 0L
            var g = 0L
            var b = 0L
            for (x in 0 until 12) {
                for (y in 0 until 12) {
                    val c = tiny.getPixel(x, y)
                    r += Color.red(c)
                    g += Color.green(c)
                    b += Color.blue(c)
                }
            }
            val hsv = FloatArray(3)
            Color.RGBToHSV((r / 144).toInt(), (g / 144).toInt(), (b / 144).toInt(), hsv)
            hsv[1] = min(hsv[1] * 1.2f, 0.55f)
            hsv[2] = 0.32f
            return Color.HSVToColor(hsv)
        }
    }
}
