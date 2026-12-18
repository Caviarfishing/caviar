package ro.caviar.afumatoare

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Supraveghează afumătoarea în fundal (la 30 s) și dă alarmă cu sunet când:
 *  - temperatura e mult sub țintă de prea mult timp,
 *  - rezistența stă oprită deși ar trebui să încălzească,
 *  - programul s-a oprit înainte de final,
 *  - sonda nu mai citește / Sonoff-ul nu mai răspunde,
 *  - programul s-a terminat.
 */
class WatchService : Service() {

    companion object {
        const val CH_RUN = "afum_run"
        const val CH_ALERT = "afum_alert3"
        const val ID_RUN = 1
        const val LOW_DELTA = 5f          // grade sub țintă
        const val LOW_MINUTES = 10        // cât timp
        const val HEAT_OFF_DELTA = 3f     // sub prag de pornire
        const val HEAT_OFF_MINUTES = 3
        const val NO_REPLY_MINUTES = 3

        fun start(ctx: Context) {
            val i = Intent(ctx, WatchService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
    }

    private lateinit var thread: HandlerThread
    private lateinit var h: Handler
    private val prefs by lazy { getSharedPreferences("afumatoare", Context.MODE_PRIVATE) }

    private var wasRunning = false
    private var lowSince = 0L
    private var heatOffSince = 0L
    private var noReplySince = 0L
    private var probeAlerted = false
    private var probeBadSince = 0L
    private var lowAlerted = false
    private var heatAlerted = false
    private var noReplyAlerted = false
    private var lastText = "Pornesc supravegherea…"

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        channels()
        val n = runNotif(lastText)
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID_RUN, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ID_RUN, n)
        wasRunning = prefs.getBoolean("watch_running", false)
        thread = HandlerThread("afum-watch").also { it.start() }
        h = Handler(thread.looper)
        h.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() { h.removeCallbacksAndMessages(null); thread.quitSafely(); super.onDestroy() }

    private val tick = object : Runnable {
        override fun run() {
            try { check() } catch (e: Exception) { }
            h.postDelayed(this, 30_000)
        }
    }

    private fun get(path: String): JSONObject? {
        val host = prefs.getString("host", "192.168.68.51") ?: return null
        return try {
            val c = URL("http://$host$path").openConnection() as HttpURLConnection
            c.connectTimeout = 4000; c.readTimeout = 4000
            val u = prefs.getString("user", null); val p = prefs.getString("pass", null)
            if (u != null && p != null)
                c.setRequestProperty("Authorization", "Basic " + Base64.encodeToString("$u:$p".toByteArray(), Base64.NO_WRAP))
            if (c.responseCode != 200) { c.disconnect(); return null }
            val s = c.inputStream.bufferedReader().readText(); c.disconnect()
            JSONObject(s)
        } catch (e: Exception) { null }
    }

    private fun num(o: JSONObject?): Float? {
        if (o == null || !o.has("value") || o.isNull("value")) return null
        val v = o.optDouble("value", Double.NaN)
        return if (v.isNaN()) null else v.toFloat()
    }

    private fun check() {
        val now = System.currentTimeMillis()
        val stare = get("/text_sensor/Stare")
        if (stare == null) {
            if (noReplySince == 0L) noReplySince = now
            if (wasRunning && !noReplyAlerted && now - noReplySince > NO_REPLY_MINUTES * 60_000L) {
                alert(10, "Afumătoarea nu răspunde",
                    "Nu mai primesc date de ${NO_REPLY_MINUTES} minute. Verifică dacă Sonoff-ul e în priză și pe Wi-Fi.")
                noReplyAlerted = true
            }
            update(if (wasRunning) "Nu răspunde de ${(now - noReplySince) / 60000} min" else "Nu găsesc afumătoarea")
            return
        }
        if (noReplyAlerted) { alert(11, "Afumătoarea răspunde din nou", "Legătura s-a refăcut.") }
        noReplySince = 0L; noReplyAlerted = false

        val st = stare.optString("value", "Oprit")
        val running = st != "Oprit"
        val t = num(get("/sensor/Temperatura"))
        val target = num(get("/sensor/Tinta"))
        val heat = get("/switch/Rezistenta")?.optBoolean("value", false) ?: false

        if (wasRunning && !running) {
            val why = get("/text_sensor/Ultima%20oprire")?.optString("value", "-") ?: "-"
            when (why) {
                "Terminat" -> alert(20, "✅ Afumarea s-a finalizat cu succes", "Programul s-a încheiat la final. Rezistența e oprită.")
                "Oprit manual" -> alert(21, "Programul a fost oprit", "Cineva a apăsat Stop (aplicație sau buton). Dacă n-ai fost tu, verifică afumătoarea.")
                else -> alert(22, "⚠️ Programul s-a oprit!", "Afumarea s-a oprit înainte de final. Verifică afumătoarea și pornește din nou programul.")
            }
        }
        wasRunning = running
        prefs.edit().putBoolean("watch_running", running).apply()

        if (!running) {
            lowSince = 0; heatOffSince = 0; lowAlerted = false; heatAlerted = false; probeAlerted = false
            update(if (t != null) "Oprită · ${fmt(t)}" else "Oprită")
            return
        }

        if (t == null) {
            if (probeBadSince == 0L) probeBadSince = now
            if (!probeAlerted && now - probeBadSince > 2 * 60_000L) {
                alert(30, "⚠️ Sonda nu citește", "Afumătoarea nu primește temperatura de peste 2 minute. Din siguranță, rezistența e oprită.")
                probeAlerted = true
            }
            update("Rulează · sonda nu citește")
            return
        }
        probeAlerted = false; probeBadSince = 0L

        if (target != null) {
            // 1) mult sub țintă prea mult timp
            if (t < target - LOW_DELTA) {
                if (lowSince == 0L) lowSince = now
                if (!lowAlerted && now - lowSince > LOW_MINUTES * 60_000L) {
                    alert(40, "⚠️ Temperatura e prea mică",
                        "Afumătoarea are ${fmt(t)}, iar ținta e ${fmt(target)} de peste $LOW_MINUTES minute. Pare să fie o problemă la încălzire.")
                    lowAlerted = true
                }
            } else { lowSince = 0; lowAlerted = false }

            // 2) rezistența oprită deși ar trebui să încălzească
            if (!heat && t <= target - HEAT_OFF_DELTA - 0.5f) {
                if (heatOffSince == 0L) heatOffSince = now
                if (!heatAlerted && now - heatOffSince > HEAT_OFF_MINUTES * 60_000L) {
                    alert(41, "⚠️ Rezistența e oprită",
                        "Temperatura e ${fmt(t)} (ținta ${fmt(target)}), dar rezistența nu pornește de $HEAT_OFF_MINUTES minute.")
                    heatAlerted = true
                }
            } else { heatOffSince = 0; heatAlerted = false }
        } else { lowSince = 0; heatOffSince = 0 }

        update("Rulează · ${fmt(t)}" + (if (target != null) " / ținta ${fmt(target)}" else "") + " · rezistența " + (if (heat) "pornită" else "oprită"))
    }

    private fun fmt(v: Float) = String.format("%.1f °C", v).replace('.', ',')

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun channels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_RUN, "Supraveghere afumătoare", NotificationManager.IMPORTANCE_LOW))
        val a = NotificationChannel(CH_ALERT, "Alarme afumătoare", NotificationManager.IMPORTANCE_HIGH)
        a.enableVibration(true); a.vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 600)
        a.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        nm.createNotificationChannel(a)
    }

    private fun runNotif(text: String): Notification =
        Notification.Builder(this, CH_RUN)
            .setSmallIcon(R.drawable.ic_afumatoare)
            .setContentTitle("Afumătoare")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openApp())
            .build()

    private fun update(text: String) {
        if (text == lastText) return
        lastText = text
        getSystemService(NotificationManager::class.java).notify(ID_RUN, runNotif(text))
    }

    private fun alert(id: Int, title: String, text: String) {
        val n = Notification.Builder(this, CH_ALERT)
            .setSmallIcon(R.drawable.ic_afumatoare)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_ALARM)
            .setContentIntent(openApp())
            .build()
        getSystemService(NotificationManager::class.java).notify(id, n)
        // aprinde ecranul scurt
        try {
            val pm = getSystemService(PowerManager::class.java)
            @Suppress("DEPRECATION")
            pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "afum:alert").acquire(5000)
        } catch (e: Exception) { }
    }
}
