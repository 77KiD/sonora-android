package org.sonora.personal

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import android.widget.Toast

/**
 * Shows a service's real website to sign in on, as the desktop's sign-in window does, and is
 * through once the site's cookies carry the one that proves the account. No script is run in the
 * page and no field of it is read.
 */
class WebLoginActivity : Activity() {
    /**
     * A downloaded language's words over the app's own; see Languages. Typed nullable because
     * [getResources] checks for a call that comes before this is set, while the activity is constructed.
     */
    private val words: Languages.Holder? = Languages.Holder()

    override fun getResources(): Resources {
        val base = super.getResources()
        return if (words == null) base else words.get(this, base)
    }

    private val clock = Handler(Looper.getMainLooper())
    private var browser: WebView? = null
    private lateinit var status: TextView
    private lateinit var kind: String
    private var done = false

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    public override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val kind = intent.getStringExtra(KIND)
        if (kind == null || !WebAccount.`is`(kind)) {
            finish()
            return
        }
        this.kind = kind
        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setBackgroundColor(getColor(R.color.up_background))
        panel.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                )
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
        status.text = getString(R.string.web_login_detail, WebAccount.name(kind))
        status.setTextColor(getColor(R.color.up_foreground))
        status.setPadding(20, 20, 20, 20)
        panel.addView(status)
        val buttons = LinearLayout(this)
        val check = Button(this)
        check.setText(R.string.youtube_check_login)
        check.setOnClickListener { look(true) }
        buttons.addView(check)
        val cancel = Button(this)
        cancel.setText(R.string.cancel)
        cancel.setOnClickListener { finish() }
        buttons.addView(cancel)
        panel.addView(buttons)
        val browser = WebView(this)
        this.browser = browser
        with(browser.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        CookieManager.getInstance().setAcceptCookie(true)
        // Apple's sign-in form is a frame from another of its hosts, which signs nobody in without its own cookies.
        CookieManager.getInstance().setAcceptThirdPartyCookies(browser, true)
        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val uri = request.url
                return !("https" == uri.scheme && allowed(uri.host))
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                look(false)
            }
        }
        panel.addView(browser, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(panel)
        browser.loadUrl(WebAccount.start(kind))
    }

    /** The service's own hosts, and for Deezer the sign-ins it offers through another account. */
    private fun allowed(host: String?): Boolean {
        if (host == null) return false
        val bases =
            if (kind == "deezer") arrayOf("deezer.com", "google.com", "apple.com", "facebook.com")
            else arrayOf("apple.com")
        return bases.any { base -> host == base || host.endsWith(".$base") }
    }

    /** Keeps the account once the cookies prove one. A sign-in that finishes without loading a page is caught by the look each second. */
    private fun look(asked: Boolean) {
        if (done || browser == null) return
        val token = WebAccount.token(kind, CookieManager.getInstance().getCookie(WebAccount.site(kind)))
        if (token.isEmpty()) {
            if (asked) status.setText(R.string.web_login_waiting)
            return
        }
        try {
            WebAccount.keep(this, kind, token)
        } catch (e: Exception) {
            if (asked) status.setText(R.string.sync_reason_storage)
            return
        }
        done = true
        Toast.makeText(this, getString(R.string.web_login_done, WebAccount.name(kind)), Toast.LENGTH_LONG).show()
        setResult(RESULT_OK, Intent().putExtra(KIND, kind))
        finish()
    }

    private val tick = object : Runnable {
        override fun run() {
            look(false)
            if (!done) clock.postDelayed(this, 1000)
        }
    }

    public override fun onResume() {
        super.onResume()
        clock.removeCallbacks(tick)
        clock.postDelayed(tick, 1000)
    }

    public override fun onPause() {
        clock.removeCallbacks(tick)
        super.onPause()
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onBackPressed() {
        val browser = browser
        if (browser != null && browser.canGoBack()) browser.goBack() else super.onBackPressed()
    }

    public override fun onDestroy() {
        clock.removeCallbacks(tick)
        browser?.let {
            it.stopLoading()
            it.destroy()
            browser = null
        }
        super.onDestroy()
    }

    companion object {
        const val KIND = "kind"
    }
}
