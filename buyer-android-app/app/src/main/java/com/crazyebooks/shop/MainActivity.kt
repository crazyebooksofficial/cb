package com.crazyebooks.shop

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.abs

/**
 * Buyer app: the live Crazy E-Books storefront in a WebView, so every change made
 * on the site shows up here without a rebuild. Same pages, same look, same flow.
 *
 * Two things the WebView has to do itself:
 *  - Payment: the checkout hands over a upi:// link. A WebView cannot open that, so we
 *    pass it to the phone's UPI apps ourselves - without this the pay button does nothing.
 *  - Swipe up to refresh: when there is nothing left to scroll (or the swipe starts on the
 *    site's bottom bar) an upward swipe reloads the page. A normal upward scroll never does.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var web: WebView

    private var touchStartX = 0f
    private var touchStartY = 0f
    private var startedOnBottomBar = false
    private var pageAtBottom = false
    private var lastRefreshAt = 0L
    private var swipeMinPx = 0f
    private var bottomBarPx = 0f

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val density = resources.displayMetrics.density
        swipeMinPx = SWIPE_MIN_DP * density
        bottomBarPx = BOTTOM_BAR_DP * density

        web = WebView(this)
        setContentView(web)

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = false
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = userAgentString + " CrazyEBooksApp/1.0"
        }

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url ?: return false
                return openOutside(url)
            }

            @Deprecated("Kept for older Android versions")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                return url != null && openOutside(Uri.parse(url))
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                pageAtBottom = false
            }
        }

        web.webChromeClient = WebChromeClient()

        // Returns false so the WebView still handles the touch: scrolling is untouched.
        web.setOnTouchListener { view, event -> trackSwipeUp(view, event) }

        web.loadUrl(HOME)
    }

    /**
     * Swipe up to refresh.
     *
     * The gesture only reloads when there is nothing left to scroll - the page is already at
     * its end, or it is short enough that it never scrolls - or when the swipe starts on the
     * site's fixed bottom bar. Anything else is an ordinary upward scroll and is left alone,
     * so reading a page can never trigger a reload.
     */
    private fun trackSwipeUp(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchStartX = event.x
                touchStartY = event.y
                startedOnBottomBar = event.y >= (view.height - bottomBarPx)
                askPageAtBottom()
            }
            MotionEvent.ACTION_UP -> {
                val sideways = event.x - touchStartX
                val up = touchStartY - event.y
                if (up >= swipeMinPx && abs(sideways) <= up * MAX_SIDEWAYS_RATIO) {
                    if (startedOnBottomBar || pageAtBottom) refresh()
                }
            }
        }
        return false
    }

    /** Reads the live scroll position from the page. On any doubt it stays false, so a broken
     *  read can only make the gesture do nothing, never reload while he is scrolling. */
    private fun askPageAtBottom() {
        if (!::web.isInitialized) return
        web.evaluateJavascript(PAGE_AT_BOTTOM_JS) { result ->
            pageAtBottom = result != null && result.contains("1")
        }
    }

    private fun refresh() {
        val now = System.currentTimeMillis()
        if (now - lastRefreshAt < REFRESH_GAP_MS) return
        lastRefreshAt = now
        web.reload()
    }

    /** True when the link was handed to another app (UPI, dialer, WhatsApp...). */
    private fun openOutside(uri: Uri): Boolean {
        val scheme = (uri.scheme ?: "").lowercase()
        val external = scheme in setOf("upi", "intent", "whatsapp", "tel", "sms", "mailto", "market")
        if (!external) return false
        return try {
            val intent = if (scheme == "intent") {
                Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
            } else {
                Intent(Intent.ACTION_VIEW, uri)
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    @Deprecated("Android 13+ uses the predictive back gesture")
    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    companion object {
        private const val HOME = "https://crazyebooksofficial.github.io/cb/"

        /** How far a finger must travel upward before it counts as a refresh swipe. */
        private const val SWIPE_MIN_DP = 90f

        /** Height of the site's bottom bar, from the bottom edge of the screen. */
        private const val BOTTOM_BAR_DP = 84f

        /** A refresh swipe must be mostly vertical: sideways travel at most 60% of it. */
        private const val MAX_SIDEWAYS_RATIO = 0.6f

        /** Two reloads closer together than this are treated as one. */
        private const val REFRESH_GAP_MS = 1500L

        private const val PAGE_AT_BOTTOM_JS =
            "(function(){try{var d=document.scrollingElement||document.documentElement;" +
                "if(!d)return 0;var gap=d.scrollHeight-(d.scrollTop+window.innerHeight);" +
                "return gap<=8?1:0;}catch(e){return 0;}})()"
    }
}
