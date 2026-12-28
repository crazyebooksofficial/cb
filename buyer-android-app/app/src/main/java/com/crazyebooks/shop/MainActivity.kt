package com.crazyebooks.shop

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity

/**
 * Buyer app: the live Crazy E-Books storefront in a WebView, so every change made
 * on the site shows up here without a rebuild.
 *
 * Payment: the checkout hands over a upi:// link. A WebView cannot open that, so we
 * pass it to the phone's UPI apps ourselves - without this the pay button does nothing.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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
        }

        web.webChromeClient = WebChromeClient()

        web.loadUrl(HOME)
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
    }
}
