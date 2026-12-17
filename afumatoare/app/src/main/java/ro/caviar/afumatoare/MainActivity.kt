package ro.caviar.afumatoare

import android.app.Activity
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

        setContentView(root)
        find(force = false)
    }

    override fun onBackPressed() {
        if (web.visibility == View.VISIBLE && web.canGoBack()) web.goBack() else super.onBackPressed()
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

    /** Verifică dacă la adresa dată răspunde afumătoarea. */
    private fun isSmoker(h: String, timeoutMs: Int): Boolean = try {
        val c = URL("http://$h/text_sensor/Stare").openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs
        val ok = c.responseCode == 200 && c.inputStream.bufferedReader().readText().contains("Stare")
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
            pool.execute { if (hit.get() == null && isSmoker(h, 800)) hit.compareAndSet(null, h) }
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
