package ro.caviar.afumatoare

import android.app.Activity
import android.app.AlertDialog
import android.os.Build
import android.util.Base64
import android.view.WindowInsets
import android.webkit.HttpAuthHandler
import android.content.Context
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Aplicația Afumătoare: deschide interfața care rulează în Sonoff (ESPHome).
 * Programul rulează în Sonoff, nu în telefon — aplicația doar afișează și trimite comenzi.
 * Găsește singură Sonoff-ul în rețeaua de acasă (adresa salvată, 192.168.68.51, apoi caută în rețea).
 */
class MainActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var status: LinearLayout
    private lateinit var msg: TextView
    private lateinit var spin: ProgressBar
    private lateinit var retry: Button
    private lateinit var manual: LinearLayout
    private var host: String? = null
    private var authTried = false
    private val bg = Color.parseColor("#141210")

    private val prefs by lazy { getSharedPreferences("afumatoare", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val root = FrameLayout(this).apply { setBackgroundColor(bg) }

        web = WebView(this).apply {
            setBackgroundColor(bg)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            visibility = View.GONE
            webViewClient = object : WebViewClient() {
                override fun onReceivedHttpAuthRequest(v: WebView, h: HttpAuthHandler, hostName: String, realm: String) {
                    val u = prefs.getString("user", null); val p = prefs.getString("pass", null)
                    if (u != null && p != null && !authTried) { authTried = true; h.proceed(u, p) }
                    else askLogin(h)
                }
                override fun onPageFinished(v: WebView, url: String) { authTried = false }
                override fun onReceivedError(v: WebView, req: WebResourceRequest, err: WebResourceError) {
                    if (req.isForMainFrame) runOnUiThread { find(force = true) }
                }
            }
        }
        root.addView(web, FrameLayout.LayoutParams(-1, -1))

        status = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(60, 60, 60, 60)
        }
        val title = TextView(this).apply {
            text = "Afumătoare"; textSize = 26f; setTextColor(Color.parseColor("#F07A2A"))
            gravity = Gravity.CENTER
        }
        spin = ProgressBar(this)
        msg = TextView(this).apply {
            textSize = 16f; setTextColor(Color.parseColor("#F3EEE8")); gravity = Gravity.CENTER
            setPadding(0, 30, 0, 30)
        }
        retry = Button(this).apply {
            text = "Încearcă din nou"; visibility = View.GONE
            setOnClickListener { find(force = true) }
        }
        val ipBox = EditText(this).apply {
            hint = "Adresa Sonoff (ex. 192.168.68.51)"
            inputType = InputType.TYPE_CLASS_PHONE
            setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            setText(prefs.getString("host", "192.168.68.51"))
        }
        val ipBtn = Button(this).apply {
            text = "Conectează la adresa asta"
            setOnClickListener {
                val h = ipBox.text.toString().trim()
                if (h.isNotEmpty()) { prefs.edit().putString("host", h).apply(); find(force = false) }
            }
        }
        manual = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setPadding(0, 40, 0, 0)
            addView(ipBox); addView(ipBtn)
        }
        status.addView(title); status.addView(spin); status.addView(msg); status.addView(retry); status.addView(manual)
        root.addView(status, FrameLayout.LayoutParams(-1, -1))

        root.setOnApplyWindowInsetsListener { v, ins ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(ins.systemWindowInsetLeft, ins.systemWindowInsetTop, ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
            }
            ins
        }
        setContentView(root)
        find(force = false)
        startWatch()
    }

    /** Cere voie la notificări și la rulare în fundal, apoi pornește supravegherea. */
    private fun startWatch() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        try {
            val pm = getSystemService(android.os.PowerManager::class.java)
            if (!pm.isIgnoringBatteryOptimizations(packageName) && !prefs.getBoolean("asked_batt", false)) {
                prefs.edit().putBoolean("asked_batt", true).apply()
                startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    android.net.Uri.parse("package:" + packageName)))
            }
        } catch (e: Exception) { }
        try { WatchService.start(this) } catch (e: Exception) { }
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        try { WatchService.start(this) } catch (e: Exception) { }
    }

    /**
     * Înapoi: ecranele din pagină (Istoric etc.) nu sunt pagini separate, deci întâi
     * apăsăm butonul lor de întoarcere/închidere din pagină. Dacă nu e niciunul,
     * întrebăm înainte de a ieși, ca să nu se închidă aplicația din greșeală.
     */
    private val backJs = """(function(){
      var re=/^\s*(←|‹|<|×|✕|✖)\s*$|înapoi|inapoi|închide|inchide|^\s*back\s*$|^\s*close\s*$/i;
      var els=document.querySelectorAll('button,a,[onclick],[role=button],.back,.close');
      for(var i=els.length-1;i>=0;i--){var e=els[i];
        if(!e.offsetParent&&getComputedStyle(e).position!=='fixed')continue;
        var t=(e.innerText||e.textContent||e.getAttribute('aria-label')||e.title||'').trim();
        if(t&&t.length<30&&re.test(t)){e.click();return 'ok';}}
      return 'no';})()"""

    override fun onBackPressed() {
        if (web.visibility != View.VISIBLE) { confirmExit(); return }
        web.evaluateJavascript(backJs) { r ->
            when {
                r != null && r.contains("ok") -> {}
                web.canGoBack() -> web.goBack()
                else -> confirmExit()
            }
        }
    }

    private fun confirmExit() {
        AlertDialog.Builder(this)
            .setMessage("Ieși din aplicație?\n\nProgramul de afumare continuă să ruleze în afumătoare.")
            .setPositiveButton("Ieși") { _, _ -> finish() }
            .setNegativeButton("Rămân", null)
            .show()
    }

    private fun showStatus(text: String, busy: Boolean) {
        web.visibility = View.GONE
        status.visibility = View.VISIBLE
        msg.text = text
        spin.visibility = if (busy) View.VISIBLE else View.GONE
        retry.visibility = if (busy) View.GONE else View.VISIBLE
        manual.visibility = if (busy) View.GONE else View.VISIBLE
    }

    private fun open(h: String) {
        host = h
        prefs.edit().putString("host", h).apply()
        status.visibility = View.GONE
        web.visibility = View.VISIBLE
        web.loadUrl("http://$h/")
    }

    /** Cere utilizatorul și parola o singură dată; le ține minte. */
    private fun askLogin(h: HttpAuthHandler) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(50, 20, 50, 0) }
        val u = EditText(this).apply { hint = "Utilizator"; setText(prefs.getString("user", "afumatoare")) }
        val p = EditText(this).apply {
            hint = "Parolă"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        box.addView(u); box.addView(p)
        AlertDialog.Builder(this)
            .setTitle("Autentificare afumătoare")
            .setView(box)
            .setCancelable(false)
            .setPositiveButton("Intră") { _, _ ->
                val uu = u.text.toString().trim(); val pp = p.text.toString()
                prefs.edit().putString("user", uu).putString("pass", pp).apply()
                authTried = true
                h.proceed(uu, pp)
            }
            .setNegativeButton("Renunță") { _, _ -> h.cancel() }
            .show()
    }

    /** Verifică dacă la adresa dată răspunde afumătoarea. */
    private fun isSmoker(h: String, timeoutMs: Int, allow401: Boolean = true): Boolean = try {
        val c = URL("http://$h/text_sensor/Stare").openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs
        val u = prefs.getString("user", null); val p = prefs.getString("pass", null)
        if (u != null && p != null)
            c.setRequestProperty("Authorization", "Basic " + Base64.encodeToString("$u:$p".toByteArray(), Base64.NO_WRAP))
        val code = c.responseCode
        // 401 = afumătoarea cu parolă (încă neintrodusă sau greșită) — tot e ea
        val ok = (code == 200 && c.inputStream.bufferedReader().readText().contains("Stare")) ||
                 (allow401 && code == 401 && c.getHeaderField("WWW-Authenticate") != null)
        c.disconnect(); ok
    } catch (e: Exception) { false }

    private fun find(force: Boolean) {
        showStatus("Caut afumătoarea în rețeaua de acasă…", true)
        Thread {
            val known = listOfNotNull(prefs.getString("host", null), "192.168.68.51", "afumatoare.local").distinct()
            var found: String? = known.firstOrNull { isSmoker(it, 1500) }
            if (found == null) found = scan()
            runOnUiThread {
                if (found != null) open(found)
                else showStatus(
                    "Nu găsesc afumătoarea.\n\nVerifică să fii pe Wi-Fi-ul de acasă și că Sonoff-ul e în priză.",
                    false
                )
            }
        }.start()
    }

    /** Caută în rețeaua locală (/24) adresa care răspunde ca afumătoare. */
    private fun scan(): String? {
        val prefix = localPrefix() ?: return null
        val pool = Executors.newFixedThreadPool(48)
        val hit = AtomicReference<String?>(null)
        for (i in 1..254) {
            val h = "$prefix.$i"
            pool.execute { if (hit.get() == null && isSmoker(h, 800, allow401 = false)) hit.compareAndSet(null, h) }
        }
        pool.shutdown()
        pool.awaitTermination(20, TimeUnit.SECONDS)
        pool.shutdownNow()
        return hit.get()
    }

    private fun localPrefix(): String? = try {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val lp: LinkProperties? = cm.getLinkProperties(cm.activeNetwork)
        lp?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress?.substringBeforeLast('.')
    } catch (e: Exception) { null }
}
