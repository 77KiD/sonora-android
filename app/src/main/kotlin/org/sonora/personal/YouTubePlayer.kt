// PlaybackService.VideoHost and Track are still package-private Java in this tree, which a public Kotlin
// class may not name. The suppression goes once they are Kotlin.
@file:Suppress("EXPOSED_SUPER_INTERFACE", "EXPOSED_PARAMETER_TYPE")

package org.sonora.personal

import android.content.Context
import android.graphics.Color
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import java.io.ByteArrayInputStream

/**
 * The YouTube player page, owned by the playback service rather than by Sonora's window, so a YouTube song
 * starts from the widget or the notification without Sonora opening. Sonora's window shows the same page
 * while it is on screen.
 */
class YouTubePlayer(private val context: Context) : PlaybackService.VideoHost {
    private val main = Handler(Looper.getMainLooper())
    private var web: PlayerWebView? = null
    private var pageReady = false
    private var away = true
    private var seen = false

    /** Scripts for the page wait until it has loaded; only the latest one counts. */
    private var pendingScript: String? = null
    private var videoGeneration = 0

    /** Whether Sonora last asked the page to play rather than to pause or stop. */
    private var wanted = false

    /** The song the page plays for Sonora, or null while another source plays. */
    @JvmField
    var videoId: String? = null

    /** The page, for Sonora's window to show; made now if there is none. */
    fun view(): View = page()

    fun showing(): Boolean = videoId != null

    /** Whether Sonora is out of sight: a pause the page sees then comes from the system, not from a tap. */
    fun away(on: Boolean) {
        if (away == on) return
        away = on
        size()
    }

    /** Whether Sonora shows the picture now. Unseen, the player shrinks and YouTube streams a small video. */
    fun seen(on: Boolean) {
        if (seen == on) return
        seen = on
        size()
    }

    private fun small(): Boolean = away || !seen

    private fun size() {
        val page = web
        if (page == null || !pageReady) return
        val small = small()
        // Nobody can tap a picture they cannot see, so while it is hidden any pause comes from the system and is undone.
        page.evaluateJavascript("sonoraAway($small)", null)
        page.evaluateJavascript("sonoraSmall($small)", null)
        // What YouTube picked, once it has had a moment to follow the new size.
        main.postDelayed({
            val now = web
            if (now != null && pageReady) {
                now.evaluateJavascript("sonoraQuality()") { q ->
                    Log.i("Sonora", "youtube " + (if (small()) "small" else "full") + " quality " + q)
                }
            }
        }, 8000)
    }

    private fun script(script: String) {
        val page = page()
        if (pageReady) page.evaluateJavascript(script, null) else pendingScript = script
    }

    fun ensure() {
        page()
    }

    /** The page there is, or a new one. */
    @Suppress("SetJavaScriptEnabled")
    private fun page(): PlayerWebView {
        web?.let { return it }
        pageReady = false
        pendingScript = null
        val page = PlayerWebView(context)
        web = page
        page.setBackgroundColor(Color.BLACK)
        val settings = page.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.mediaPlaybackRequiresUserGesture = false
        // Keeps the page's process important while the screen is off, so the song plays on in the background.
        page.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        page.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean = request.isForMainFrame

            override fun onPageFinished(view: WebView, url: String) {
                if (view !== web || !url.startsWith("https://org.sonora.personal")) return
                pageReady = true
                view.evaluateJavascript("sonoraAway(${small()})", null)
                view.evaluateJavascript("sonoraSmall(${small()})", null)
                val waiting = pendingScript
                pendingScript = null
                if (waiting != null) view.evaluateJavascript(waiting, null)
            }

            // The system killed the page's process, most often for memory while Sonora is in the background. A WebView
            // that does not handle this takes the whole app down with it; instead the page is dropped and made again.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                Log.w("Sonora", "youtube page process gone, crashed " + detail.didCrash())
                if (view !== web) {
                    view.destroy()
                    return true
                }
                val generation = videoGeneration
                val had = videoId != null
                val play = wanted
                // The view is the page here.
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
                web = null
                pageReady = false
                pendingScript = null
                videoId = null
                if (had) main.post { PlaybackService.videoGone(generation, play) }
                return true
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest): WebResourceResponse? =
                if (YouTubeAds.blocked(request.url)) {
                    WebResourceResponse("text/plain", "utf-8", 204, "No Content", null, ByteArrayInputStream(ByteArray(0)))
                } else {
                    null
                }
        }
        page.webChromeClient = WebChromeClient()
        val owner: WebView = page
        page.addJavascriptInterface(object {
            @JavascriptInterface
            fun error(code: Int) {
                Log.w("Sonora", "youtube error $code $videoId")
                main.post {
                    if (web === owner && videoId != null) {
                        Toast.makeText(context, R.string.youtube_error, Toast.LENGTH_LONG).show()
                        PlaybackService.videoState(videoGeneration, -2, 0, 0)
                    }
                }
            }

            /** Whether another app makes sound now; this page's own video is paused when it asks. */
            @JavascriptInterface
            fun othersPlaying(): Boolean = (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isMusicActive

            @JavascriptInterface
            fun interrupted() {
                main.post { if (web === owner && videoId != null) PlaybackService.videoInterrupted(videoGeneration) }
            }

            @JavascriptInterface
            fun state(state: Int, position: Double, duration: Double) {
                main.post {
                    if (web === owner && videoId != null) {
                        PlaybackService.videoState(videoGeneration, state, (position * 1000).toLong(), (duration * 1000).toLong())
                    }
                }
            }
        }, "Sonora")
        // Out of any window the page still needs a size: YouTube's player does not play in a tiny frame.
        page.detachedSize(context.resources.displayMetrics.widthPixels)
        try {
            context.assets.open("youtube-player.html").use { stream ->
                page.loadDataWithBaseURL("https://org.sonora.personal/", stream.readBytes().toString(Charsets.UTF_8), "text/html", "utf-8", null)
            }
        } catch (e: Exception) {
            Toast.makeText(context, R.string.youtube_error, Toast.LENGTH_LONG).show()
        }
        return page
    }

    /** Puts the page away a while after nothing plays in it: its process holds some two hundred megabytes. */
    private val retire = Runnable {
        if (videoId == null && web != null) {
            Log.i("Sonora", "youtube page put away")
            destroy()
        }
    }

    fun retire() {
        main.removeCallbacks(retire)
        if (web != null && videoId == null) main.postDelayed(retire, 20000)
    }

    fun destroy() {
        videoId = null
        val page = web
        if (page != null) {
            (page.parent as? ViewGroup)?.removeView(page)
            page.removeJavascriptInterface("Sonora")
            page.loadUrl("about:blank")
            page.stopLoading()
            page.destroy()
            web = null
        }
    }

    override fun video(action: String, track: Track?, generation: Int, position: Long) {
        if (action == "destroy") {
            destroy()
            return
        }
        if (action == "load" || action == "resume" || action == "crossfade") {
            wanted = true
        } else if (action == "pause" || action == "park" || action == "close" || action == "fadeout" || action == "restore") {
            wanted = false
        }
        val id = if (track == null) "" else track.id.replace(UNSAFE, "")
        // Fades between songs; position carries the fade's length.
        if (action == "crossfade") {
            videoGeneration = generation
            videoId = track!!.id
            script("sonoraCross('$id',$position)")
            return
        }
        if (action == "fadeout") {
            videoId = null
            if (web != null) script("sonoraFadeOut($position)")
            return
        }
        if (action == "close") {
            videoId = null
            if (web != null) script("sonoraPause()")
            return
        }
        if (action == "load" || action == "restore") {
            if (action == "restore" && web != null && track!!.id == videoId) return
            videoGeneration = generation
            videoId = track!!.id
            script((if (action == "load") "sonoraLoad('" else "sonoraCue('") + id + "')")
            return
        }
        if (action == "resume" && (web == null || track!!.id != videoId)) {
            videoGeneration = generation
            videoId = track!!.id
            script("sonoraLoad('$id')")
            return
        }
        if (web == null || track!!.id != videoId) return
        val run = when (action) {
            "pause" -> "sonoraPause()"
            "park" -> "sonoraPark()"
            "resume" -> "sonoraPlay()"
            "seek" -> "if(player)player.seekTo(" + (position / 1000.0) + ",true)"
            else -> ""
        }
        if (run.isNotEmpty()) script(run)
    }

    private companion object {
        /** What a video id never holds; anything else is cut before the id goes into a script. */
        val UNSAFE = Regex("[^A-Za-z0-9_-]")
    }
}
