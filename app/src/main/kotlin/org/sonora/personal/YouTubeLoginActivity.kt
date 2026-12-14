package org.sonora.personal

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Displays the real Google/YouTube website; no scripts or password fields are injected. */
class YouTubeLoginActivity : Activity() {
    private lateinit var browser: WebView
    private lateinit var status: TextView
    private var busy = false

    @Volatile
    private var closed = false
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()

    @SuppressLint("SetJavaScriptEnabled")
    public override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setBackgroundColor(getColor(R.color.up_background))
        panel.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                panel.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                panel.setPadding(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom,
                )
            }
            insets
        }
        status = TextView(this)
        status.setText(R.string.youtube_login_detail)
        status.setTextColor(getColor(R.color.up_foreground))
        status.setPadding(20, 20, 20, 20)
        panel.addView(status)
        val buttons = LinearLayout(this)
        val check = Button(this)
        check.setText(R.string.youtube_check_login)
        check.setOnClickListener { check() }
        buttons.addView(check)
        val cancel = Button(this)
        cancel.setText(R.string.cancel)
        cancel.setOnClickListener { finish() }
        buttons.addView(cancel)
        panel.addView(buttons)
        browser = WebView(this)
        browser.settings.javaScriptEnabled = true
        browser.settings.domStorageEnabled = true
        browser.settings.allowFileAccess = false
        browser.settings.allowContentAccess = false
        browser.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        CookieManager.getInstance().setAcceptCookie(true)
        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val uri = request.url
                val host = uri.host
                val allowed = "https" == uri.scheme && host != null &&
                    (host == "youtube.com" || host.endsWith(".youtube.com") || host == "google.com" || host.endsWith(".google.com"))
                if (allowed) {
                    status.text = host
                    return false
                }
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if ("music.youtube.com" == Uri.parse(url).host) check()
            }
        }
        panel.addView(browser, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(panel)
        browser.loadUrl("https://music.youtube.com/")
    }

    @Suppress("NULLABILITY_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
    private fun check() {
        if (busy || closed) return
        val cookie = CookieManager.getInstance().getCookie("https://music.youtube.com/")
        if (cookie == null ||
            (YouTubeAccount.cookie(cookie, "SAPISID").isEmpty() && YouTubeAccount.cookie(cookie, "__Secure-3PAPISID").isEmpty())
        ) {
            status.setText(R.string.youtube_login_detail)
            return
        }
        if (browser.url == null || "music.youtube.com" != Uri.parse(browser.url).host) {
            status.setText(R.string.youtube_return_music)
            browser.loadUrl("https://music.youtube.com/")
            return
        }
        var fallback = 0
        try {
            // An address with no authuser throws here as well, and zero stays.
            fallback = Integer.parseInt(Uri.parse(browser.url).getQueryParameter("authuser"))
        } catch (ignored: Exception) {
        }
        val fallbackUser = fallback
        busy = true
        status.setText(R.string.youtube_verifying)
        // Read only YouTube Music's account context, never Google login form fields.
        browser.evaluateJavascript(
            "(function(){var c=window.ytcfg;return JSON.stringify({index:c&&c.get?c.get('SESSION_INDEX'):null,page:c&&c.get?c.get('DELEGATED_SESSION_ID'):null});})()",
        ) { value ->
            if (closed) return@evaluateJavascript
            var index = fallbackUser
            var page = ""
            try {
                val decoded = JSONTokener(value).nextValue()
                val config = JSONObject("$decoded")
                index = config.optInt("index", fallbackUser)
                page = config.optString("page", "")
                if (page == "null") page = ""
            } catch (ignored: Exception) {
            }
            val user = index
            val selectedPage = page
            worker.execute {
                try {
                    YouTubeAccount(this).accept(cookie, user, selectedPage) { !closed }
                    runOnUiThread {
                        if (!closed) {
                            setResult(RESULT_OK, Intent())
                            finish()
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        if (!closed) {
                            busy = false
                            status.setText(R.string.youtube_login_failed)
                        }
                    }
                }
            }
        }
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onBackPressed() {
        if (browser.canGoBack()) browser.goBack() else super.onBackPressed()
    }

    public override fun onDestroy() {
        closed = true
        browser.stopLoading()
        browser.destroy()
        worker.shutdown()
        super.onDestroy()
    }
}
