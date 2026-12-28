package ro.dunare.widget

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.webkit.GeolocationPermissions
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader

/** Interfața aplicației (de la 3.12): designul v28, servit din fișierele din aplicație, cu date live.
 *  La fiecare deschidere: varianta cu link arată fereastra de actualizare dacă e o versiune nouă;
 *  varianta din Google Play folosește fereastra de actualizare a Google. */
class WebActivity : Activity() {
    private lateinit var web: WebView
    private var geoCb: GeolocationPermissions.Callback? = null
    private var geoOrigin: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#0B1A2B")
        window.navigationBarColor = Color.parseColor("#0B1A2B")
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#0B1A2B"))
        web.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; setGeolocationEnabled(true)
            allowFileAccess = false; mediaPlaybackRequiresUserGesture = true
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(r.url)
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url
                if (u.host == "appassets.androidplatform.net") return false
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                return true
            }
        }
        web.settings.setSupportMultipleWindows(true)
        web.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                    callback.invoke(origin, true, false)
                } else {
                    geoCb = callback; geoOrigin = origin
                    requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 7)
                }
            }
            // linkuri target=_blank (TikTok, YouTube, Facebook, WhatsApp) -> aplicațiile lor
            override fun onCreateWindow(v: WebView, isDialog: Boolean, isUserGesture: Boolean, msg: android.os.Message): Boolean {
                val tmp = WebView(this@WebActivity)
                tmp.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(w: WebView, r: WebResourceRequest): Boolean {
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, r.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        w.destroy(); return true
                    }
                }
                (msg.obj as WebView.WebViewTransport).webView = tmp; msg.sendToTarget(); return true
            }
        }
        setContentView(web)
        if (savedInstanceState != null) web.restoreState(savedInstanceState)
        else web.loadUrl("https://appassets.androidplatform.net/assets/v28/index.html")
        UpdateWorker.schedule(this)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !getSharedPreferences("web", MODE_PRIVATE).getBoolean("askedNotif", false)) {
            getSharedPreferences("web", MODE_PRIVATE).edit().putBoolean("askedNotif", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 8)
        }
    }

    override fun onResume() {
        super.onResume()
        if (BuildConfig.FLAVOR == "play") playUpdate() else Thread {
            runCatching { AppUpdater.check(this, 0L) }
            if (AppUpdater.pendingUpdateReady(this)) runOnUiThread { showUpdateDialog() }
        }.start()
    }

    private var updDialog: android.app.AlertDialog? = null
    private fun showUpdateDialog() {
        if (isFinishing || updDialog?.isShowing == true) return
        updDialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Actualizare disponibilă")
            .setMessage("Este gata o versiune nouă Caviar Weather. Instalează acum?")
            .setPositiveButton("Actualizează") { _, _ ->
                AppUpdater.installIntent(this)?.let { runCatching { startActivity(it) } }
            }
            .setNegativeButton("Mai târziu", null)
            .show()
    }

    private val playUpdates by lazy { com.google.android.play.core.appupdate.AppUpdateManagerFactory.create(this) }
    private fun playUpdate() {
        playUpdates.appUpdateInfo.addOnSuccessListener { info ->
            val avail = info.updateAvailability()
            if (avail == com.google.android.play.core.install.model.UpdateAvailability.UPDATE_AVAILABLE ||
                avail == com.google.android.play.core.install.model.UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS) {
                val type = com.google.android.play.core.install.model.AppUpdateType.IMMEDIATE
                if (info.isUpdateTypeAllowed(type)) runCatching {
                    playUpdates.startUpdateFlowForResult(info, this,
                        com.google.android.play.core.appupdate.AppUpdateOptions.newBuilder(type).build(), 9)
                }
            }
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        if (code == 7) { geoCb?.invoke(geoOrigin, res.any { it == PackageManager.PERMISSION_GRANTED }, false); geoCb = null }
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (web.canGoBack()) web.goBack() else super.onBackPressed() }
}
