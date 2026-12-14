package org.sonora.personal

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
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

/**
 * Shows Last.fm's or Libre.fm's own page to approve the link on. The desktop waits for that page to come back
 * to a listener on the computer; here the page's way back is caught as it is about to load, and the token it
 * carries is handed to the app. No script is run in the page and no field of it is read.
 */
class ScrobbleLoginActivity : Activity() {
    /**
     * A downloaded language's words over the app's own; see Languages. Still null while Activity's own
     * constructor runs, which may already ask for the resources.
     */
    private val words: Languages.Holder? = Languages.Holder()

    override fun getResources(): Resources {
        val base = super.getResources()
        return if (words == null) base else words.get(this, base)
    }

    private var browser: WebView? = null
    private var callback: String? = null
    private var done = false

    @SuppressLint("SetJavaScriptEnabled")
    public override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val url = intent.getStringExtra(URL)
        val callback = intent.getStringExtra(CALLBACK)
        this.callback = callback
        if (url == null || !url.startsWith("https://") || callback == null || callback.isEmpty()) {
            finish()
            return
        }
        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setBackgroundColor(getColor(R.color.up_background))
        panel.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                panel.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                panel.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        val bar = LinearLayout(this)
        bar.gravity = Gravity.CENTER_VERTICAL
        val status = TextView(this)
        status.text = intent.getStringExtra(TITLE)
        status.setTextColor(getColor(R.color.up_foreground))
        status.setPadding(20, 20, 20, 20)
        bar.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        val cancel = Button(this)
        cancel.setText(R.string.cancel)
        cancel.setOnClickListener { finish() }
        bar.addView(cancel)
        panel.addView(bar)
        val browser = WebView(this)
        this.browser = browser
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
                if (back(uri)) return true
                return "https" != uri.scheme
            }

            // A way back that arrives without being asked about first is still never loaded.
            override fun onPageStarted(view: WebView, address: String, icon: Bitmap?) {
                if (back(Uri.parse(address))) view.stopLoading()
            }
        }
        panel.addView(browser, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(panel)
        browser.loadUrl(url)
    }

    /** Whether this address is the approval coming back; its token ends the screen. */
    private fun back(uri: Uri): Boolean {
        if (!uri.toString().startsWith(callback!!)) return false
        if (done) return true
        val token = uri.getQueryParameter("token")
        done = true
        if (!token.isNullOrEmpty()) setResult(RESULT_OK, Intent().putExtra(TOKEN, token))
        finish()
        return true
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onBackPressed() {
        val browser = browser
        if (browser != null && browser.canGoBack()) browser.goBack() else super.onBackPressed()
    }

    public override fun onDestroy() {
        browser?.let {
            it.stopLoading()
            it.destroy()
            browser = null
        }
        super.onDestroy()
    }

    companion object {
        const val URL = "url"
        const val CALLBACK = "callback"
        const val TITLE = "title"
        const val TOKEN = "token"
    }
}
