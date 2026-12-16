package ro.caviar.afumatoare

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Deschide pagina oficială de login eWeLink. După login, eWeLink trimite înapoi un cod
 * la adresa de redirect; o prindem aici (pagina nu trebuie să existe) și o schimbăm pe token.
 */
class LoginActivity : Activity() {

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val redirect = Prefs.redirectUrl(this)
        val web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                handle(request.url)

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (handle(Uri.parse(url))) view.stopLoading()
            }

            private var done = false

            private fun handle(uri: Uri): Boolean {
                if (!uri.toString().startsWith(redirect)) return false
                if (done) return true
                done = true
                val code = uri.getQueryParameter("code")
                val region = uri.getQueryParameter("region") ?: "eu"
                if (code.isNullOrEmpty()) {
                    fail("Login anulat sau fără cod.")
                    return true
                }
                Thread {
                    try {
                        Ewelink(this@LoginActivity).exchangeCode(code, region)
                        runOnUiThread { setResult(RESULT_OK); finish() }
                    } catch (e: Exception) {
                        runOnUiThread { fail("Nu am putut obține accesul: ${e.message}") }
                    }
                }.start()
                return true
            }
        }
        setContentView(web)
        web.loadUrl(Ewelink.authUrl(Prefs.appId(this), Prefs.appSecret(this), redirect))
    }

    private fun fail(msg: String) {
        AlertDialog.Builder(this)
            .setTitle("Conectare eWeLink")
            .setMessage(msg)
            .setPositiveButton("OK") { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }
}
