package ro.dunare.widget

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Varianta cu link: după ce omul și-a trimis adresa de Gmail, verificăm dacă a fost adăugat în lista de testeri din Google Play.
 * Lista publică conține doar coduri SHA-256 ale adreselor (nu adresele), scrise de verificarea din oră în oră.
 */
object TesterCheck {
    private const val LIST_URL = "https://docs.google.com/spreadsheets/d/e/2PACX-1vSSXQR5MpkeUAMMI3a12AS1eY0MqWOvOexDloVFyyDkCKxvw2rLYak7JJPmtgUc_1h594e_7ejfSQ-y/pub?gid=1951173274&single=true&output=csv"
    private const val CHANNEL = "testeri"
    private const val NOTIF_ID = 4711

    fun prefs(ctx: Context) = ctx.getSharedPreferences("playhelp", Context.MODE_PRIVATE)

    fun hash(mail: String): String = MessageDigest.getInstance("SHA-256")
        .digest(mail.trim().lowercase().toByteArray()).joinToString("") { "%02x".format(it) }

    /** Rulează pe un fir de fundal. Întoarce true dacă tocmai a fost găsit activat. */
    fun check(ctx: Context): Boolean {
        if (BuildConfig.FLAVOR != "direct") return false
        val p = prefs(ctx)
        val mail = p.getString("mail", "").orEmpty()
        if (!p.getBoolean("sent", false) || mail.isBlank() || p.getBoolean("activated", false)) return false
        val body = runCatching {
            val c = URL(LIST_URL + "&t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 15000; c.instanceFollowRedirects = true
            val t = c.inputStream.bufferedReader().readText(); c.disconnect(); t
        }.getOrNull() ?: return false
        val h = hash(mail)
        if (body.lineSequence().none { it.trim().trim('"').equals(h, ignoreCase = true) }) return false
        p.edit().putBoolean("activated", true).putBoolean("showActivated", true).apply()
        notifyActivated(ctx)
        return true
    }

    private fun notifyActivated(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Testeri Google Play", NotificationManager.IMPORTANCE_HIGH))
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(ctx, 9, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(ctx, CHANNEL) else android.app.Notification.Builder(ctx)
        val n = b.setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("🎉 Acum ești tester autorizat!")
            .setContentText("Apasă aici pentru confirmare în Google Play")
            .setContentIntent(pi).setAutoCancel(true).build()
        nm.notify(NOTIF_ID, n)
    }
}
