package com.crazyebooks.shop

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.URLUtil
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import kotlin.math.abs

/**
 * Buyer app: the live Crazy E-Books storefront in a WebView, so every change made
 * on the site shows up here without a rebuild. Same pages, same look, same flow.
 *
 * Two things the WebView has to do itself:
 *  - Payment: the checkout hands over a upi:// link. A WebView cannot open that, so we
 *    pass it to the phone's UPI apps ourselves - without this the pay button does nothing.
 *  - Downloading the payment QR: the site saves it as a blob: URL, which a WebView silently
 *    drops. We read the QR canvas inside the page and write the PNG to the phone's Downloads
 *    folder ourselves, so the payer can pick it from the gallery in GPay/PhonePe/Paytm.
 *  - Pull to refresh: a downward drag from the very top of the page reloads it.
 *  - Admin chrome: the site's Admin toggle is hidden inside the app unless the admin turns it
 *    on with a two-second press on the logo, and that choice survives a restart.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var web: WebView

    private var touchStartX = 0f
    private var touchStartY = 0f
    private var startedOnBottomBar = false
    private var pageAtTop = false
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
                return routeUrl(url)
            }

            @Deprecated("Kept for older Android versions")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                return url != null && routeUrl(Uri.parse(url))
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                pageAtTop = false
                injectQrBridge()
                injectAdminChrome()
                injectAppOnlyChrome()
                web.evaluateJavascript(ADMIN_LONG_PRESS_JS, null)
            }
        }

        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(QrBridge(), "CebApp")
        web.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            when {
                url.startsWith("data:image/png;base64,") ->
                    savePngBase64(url.substringAfter("base64,"), "crazy-ebooks-qr-" + System.currentTimeMillis())
                url.startsWith("blob:") ->
                    /* A blob cannot be fetched by the app; ask the page to hand us its bytes. */
                    web.evaluateJavascript(blobToBase64Js(url), null)
                url.startsWith("http") -> downloadWithManager(url, userAgent, contentDisposition, mimeType)
                else -> toast("This download is not supported in the app: " + url.take(60))
            }
        }

        // Returns false so the WebView still handles the touch: scrolling is untouched.
        web.setOnTouchListener { view, event -> trackPullDown(view, event) }

        web.loadUrl(HOME)
    }

    /**
     * Pull to refresh.
     *
     * The drag has to start with the page already at the very top and travel downward, so an
     * ordinary scroll can never trigger a reload. Anything else is left to the WebView.
     */
    private fun trackPullDown(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchStartX = event.x
                touchStartY = event.y
                startedOnBottomBar = event.y >= (view.height - bottomBarPx)
                askPageAtTop()
            }
            MotionEvent.ACTION_UP -> {
                val sideways = event.x - touchStartX
                val down = event.y - touchStartY
                if (pageAtTop && down >= swipeMinPx && abs(sideways) <= down * MAX_SIDEWAYS_RATIO) refresh()
            }
        }
        return false
    }

    /** Reads the live scroll position from the page. On any doubt it stays false, so a broken
     *  read can only make the gesture do nothing, never reload while he is scrolling. */
    private fun askPageAtTop() {
        if (!::web.isInitialized) return
        web.evaluateJavascript(PAGE_AT_TOP_JS) { result ->
            pageAtTop = result != null && result.contains("1")
        }
    }

    /**
     * Writes the QR PNG into the phone's Downloads folder. On Android 10+ this needs no storage
     * permission and MediaStore also makes it visible to the gallery, which is what GPay/PhonePe
     * read when the payer picks "choose from gallery".
     */
    private fun savePngBase64(base64: String, name: String): Boolean {
        if (base64.isBlank()) { toast("Could not save the QR: the image came through empty"); return false }
        return try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            if (bytes.isEmpty()) { toast("Could not save the QR: the image came through empty"); return false }
            val fileName = if (name.lowercase().endsWith(".png")) name else "$name.png"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "image/png")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CrazyEBooks")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri == null) { toast("Could not save the QR: the phone refused a Downloads entry"); return false }
                val out = contentResolver.openOutputStream(uri)
                if (out == null) { toast("Could not save the QR: could not open the file"); return false }
                out.use { it.write(bytes) }
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                contentResolver.update(uri, done, null, null)
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CrazyEBooks")
                if (!dir.exists()) dir.mkdirs()
                File(dir, fileName).writeBytes(bytes)
            }
            toast("QR saved to Downloads/CrazyEBooks: $fileName")
            true
        } catch (e: SecurityException) {
            toast("Storage permission is off for this app. Settings > Apps > Crazy E-Books > Permissions > Storage, then tap Download again.")
            false
        } catch (e: Exception) {
            toast("Could not save the QR: " + (e.message ?: e.javaClass.simpleName))
            false
        }
    }

    /** What the page calls when its own save button cannot finish the job. */
    inner class QrBridge {
        @JavascriptInterface
        fun savePngBase64(base64: String, name: String) {
            this@MainActivity.savePngBase64(base64, if (name.isBlank()) "crazy-ebooks-qr" else name)
        }

        @JavascriptInterface
        fun adminMode(): Boolean = adminOn()

        @JavascriptInterface
        fun toggleAdmin() {
            val next = !adminOn()
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ADMIN, next).apply()
            runOnUiThread {
                Toast.makeText(this@MainActivity, if (next) "Admin mode on" else "Admin mode off", Toast.LENGTH_SHORT).show()
                injectAdminChrome()
            }
        }
    }

    private fun adminOn(): Boolean = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ADMIN, false)

    /**
     * Reads the QR the page has drawn and hands the PNG to the app. The site's own download
     * uses a blob: URL, which a WebView drops without a word - this is the path that works.
     */
    /**
     * 1.0.7: this app is already the full screen, so controls that only make sense in a
     * browser are removed here and only here. The site keeps its normal behaviour in a
     * real browser because the style is injected by the app, not added to the page.
     */
    private fun injectAppOnlyChrome() {
        try {
            web.evaluateJavascript(APP_ONLY_JS, null)
        } catch (_: Throwable) {
        }
    }

    private fun injectQrBridge() {
        web.evaluateJavascript(QR_BRIDGE_JS, null)
    }

    /**
     * Drives the site's own Admin switch instead of hiding anything with CSS. Hiding the admin
     * dialog from the outside left the page thinking a dialog was open, which stuck the body in
     * modal mode - no bottom nav, and a home screen with only the hero on it.
     */
    private fun injectAdminChrome() {
        val want = adminOn()
        val js = "(function(){try{if(typeof ceSetAdminPortalEnabled!=='function')return 0;" +
            "var want=" + want + ";" +
            "if(typeof ceIsAdminPortalEnabled==='function'&&ceIsAdminPortalEnabled()===want)return 1;" +
            "ceSetAdminPortalEnabled(want);return 1;}catch(e){return 0;}})()"
        web.evaluateJavascript(js, null)
    }

    /** Books, samples and anything else served over http(s): the system downloader saves it in
     *  Downloads and shows its own progress notification, so a tap always ends in a real file. */
    private fun downloadWithManager(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        try {
            val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val req = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimeType)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "CrazyEBooks/$name")
                if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
            }
            val dm = getSystemService(DownloadManager::class.java)
            if (dm == null) { toast("Could not start the download"); return }
            dm.enqueue(req)
            toast("Downloading $name - it lands in Downloads/CrazyEBooks")
        } catch (e: Exception) {
            toast("Download failed: " + (e.message ?: "unknown error"))
        }
    }

    private fun blobToBase64Js(blobUrl: String): String {
        val safe = blobUrl.replace("'", "")
        return "(function(){try{fetch('" + safe + "').then(function(r){return r.blob();}).then(function(b){" +
            "var fr=new FileReader();fr.onload=function(){try{var d=String(fr.result);" +
            "CebApp.savePngBase64(d.substring(d.indexOf('base64,')+7),'crazy-ebooks-qr');}catch(e){}};" +
            "fr.readAsDataURL(b);});return 1;}catch(e){return 0;}})()"
    }

    private fun toast(msg: String) {
        runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
    }

    private fun refresh() {
        val now = System.currentTimeMillis()
        if (now - lastRefreshAt < REFRESH_GAP_MS) return
        lastRefreshAt = now
        web.reload()
    }

    /**
     * blob: and data: never leave the app. A WebView that tries to open one hands it to the system,
     * which answers "No app on this phone can open that link" - that was the buyer's download error.
     * They are consumed here and saved through the bridge instead.
     */
    private fun routeUrl(uri: Uri): Boolean {
        val scheme = (uri.scheme ?: "").lowercase()
        if (scheme == "blob" || scheme == "data") {
            val text = uri.toString()
            if (text.startsWith("data:image/png;base64,")) {
                savePngBase64(text.substringAfter("base64,"), "crazy-ebooks-qr-" + System.currentTimeMillis())
            } else if (text.startsWith("blob:")) {
                web.evaluateJavascript(blobToBase64Js(text), null)
            } else {
                toast("That link cannot be opened inside the app")
            }
            return true
        }
        return openOutside(uri)
    }

    /** True when the link was handed to another app (UPI, dialer, WhatsApp...). */
    private fun openOutside(uri: Uri): Boolean {
        val scheme = (uri.scheme ?: "").lowercase()
        /* Only a real app scheme may become an intent. blob:, data: and file: stay in the app. */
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

        private const val PREFS = "ceb_app"
        private const val KEY_ADMIN = "admin_mode"

        /**
         * Hides, inside the app only: the header fullscreen control (its browser fallback
         * toast "Fullscreen is unavailable in this browser view" is what Akki hit), the
         * "Try our APK" install button and chat chip (pointless inside the app), and any
         * link that would download the APK from inside the app.
         */
        private const val APP_ONLY_JS = """
(function(){
  try{
    var CSS = '#ceWinMax{display:none !important}'
            + '#ceAdminPortalToggle{display:none !important}'
            + '#ceInstallApkWrap{display:none !important}'
            + '#ceAskApkChip{display:none !important}'
            + 'a[data-ce-apk]{display:none !important}';
    function paint(){
      try{
        if(document.documentElement.getAttribute('data-ce-app') !== '1'){
          document.documentElement.setAttribute('data-ce-app','1');
        }
        var s=document.getElementById('ceAppOnlyCss');
        if(!s){
          s=document.createElement('style');
          s.id='ceAppOnlyCss';
          (document.head||document.documentElement).appendChild(s);
        }
        if(s.textContent!==CSS) s.textContent=CSS;
      }catch(e){}
    }
    paint();
    ['DOMContentLoaded','load','popstate','hashchange','pageshow'].forEach(function(ev){
      window.addEventListener(ev, paint, true);
    });
    /* The site re-inserts its header controls after boot, so a one-shot style is not enough:
       keep watching and put the style back whenever the page touches the DOM. paint() is a
       no-op once everything is in place, so the observer cannot loop. */
    try{
      new MutationObserver(paint).observe(document.documentElement,
        {childList:true, subtree:true, attributes:true, attributeFilter:['class','data-ce-app']});
    }catch(e){}
    setInterval(paint, 2000);
  }catch(e){}
})();
"""

        private const val PAGE_AT_TOP_JS =
            "(function(){try{var d=document.scrollingElement||document.documentElement;" +
                "if(!d)return 0;return d.scrollTop<=2?1:0;}catch(e){return 0;}})()"

        /**
         * Wraps the page's QR save so the PNG is handed to the app instead of a blob: URL.
         * The page draws the QR on a canvas inside #upiQrDynamic; we read that canvas.
         */
        private const val QR_BRIDGE_JS = "(function(){try{" +
            "if(window.__cebQrHook)return 1;window.__cebQrHook=1;" +
            "function grab(){var box=document.getElementById('upiQrDynamic');if(!box)return null;" +
            "var c=box.querySelector('canvas');if(c&&c.toDataURL){try{return c.toDataURL('image/png');}catch(e){}}" +
            "var img=box.querySelector('img');if(img&&img.src&&img.src.indexOf('data:image')===0)return img.src;" +
            "return null;}" +
            "document.addEventListener('click',function(ev){" +
            "var t=ev.target;var btn=t&&t.closest?t.closest('#ceSaveQrBtn'):null;" +
            "if(!btn)return;var data=grab();if(!data)return;" +
            "if(!window.CebApp||typeof CebApp.savePngBase64!=='function')return;" +
            "var b64=data.substring(data.indexOf('base64,')+7);if(!b64)return;" +
            "try{CebApp.savePngBase64(b64,'crazy-ebooks-qr');}catch(e){return;}" +
            "try{ev.preventDefault();ev.stopPropagation();}catch(e){}" +
            "},true);return 1;}catch(e){return 0;}})()"

        /** Two-second press on the logo reveals or hides the admin toggle. */
        private const val ADMIN_LONG_PRESS_JS = "(function(){try{" +
            "if(window.__cebLpHook)return 1;window.__cebLpHook=1;" +
            "var t=null;function start(){t=setTimeout(function(){t=null;try{CebApp.toggleAdmin();}catch(e){}} ,2000);}" +
            "function cancel(){if(t){clearTimeout(t);t=null;}}" +
            "document.addEventListener('touchstart',function(ev){var el=ev.target;" +
            "if(!el||!el.closest)return;var logo=el.closest('.ce-logo, header a[href=\'#home\'], #ceBanner img');" +
            "if(!logo)return;if(ev.touches&&ev.touches.length>1)return;start();},{passive:true});" +
            "['touchend','touchmove','touchcancel','scroll'].forEach(function(n){document.addEventListener(n,cancel,{passive:true});});" +
            "return 1;}catch(e){return 0;}})()"
    }
}
