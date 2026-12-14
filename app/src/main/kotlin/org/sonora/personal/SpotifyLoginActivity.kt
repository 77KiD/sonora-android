package org.sonora.personal

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Shows Spotify's site; PKCE, state, token exchange and grant storage stay in upstream Rust. */
class SpotifyLoginActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var browser: WebView
    private lateinit var status: TextView
    private lateinit var account: SpotifyAccount
    private var closed = false
    private var loaded = false
    private var forwarded = false

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    public override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        account = SpotifyAccount.get(this)
        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setBackgroundColor(getColor(R.color.up_background))
        panel.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                panel.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                panel.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom
                )
            }
            insets
        }
        status = TextView(this)
        status.setText(R.string.spotify_web_detail)
        status.setTextColor(getColor(R.color.up_foreground))
        status.setPadding(20, 20, 20, 20)
        panel.addView(status)
        val back = Button(this)
        back.setText(R.string.spotify_return)
        back.setOnClickListener { finish() }
        panel.addView(back)
        browser = WebView(this)
        with(browser.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val uri = request.url
                if (SpotifyWeb.isRedirect(uri)) {
                    if (!forwarded) {
                        forwarded = true
                        status.setText(R.string.spotify_connecting)
                        account.finishWeb(uri) { success, message ->
                            if (closed) return@finishWeb
                            if (success) {
                                setResult(RESULT_OK, Intent())
                                finish()
                            } else {
                                status.setText(if (message == 0) R.string.spotify_web_failed else message)
                            }
                        }
                    }
                    return true
                }
                val host = uri.host
                val allowed = "https" == uri.scheme && host != null &&
                    (host == "spotify.com" || host.endsWith(".spotify.com") || host == "google.com" ||
                        host.endsWith(".google.com") || host == "appleid.apple.com")
                if (allowed) {
                    status.text = host
                    return false
                }
                return true
            }
        }
        panel.addView(browser, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(panel)
        // Signed in as the user's own app: Spotify's page is opened straight away and its answer is read here.
        if (!account.web()) {
            finish()
            return
        }
        try {
            loaded = true
            browser.loadUrl(SpotifyWeb.authorizeUrl(this))
        } catch (e: Exception) {
            status.setText(R.string.spotify_web_failed)
        }
    }

    public override fun onDestroy() {
        closed = true
        main.removeCallbacksAndMessages(null)
        browser.stopLoading()
        browser.destroy()
        super.onDestroy()
    }
}
