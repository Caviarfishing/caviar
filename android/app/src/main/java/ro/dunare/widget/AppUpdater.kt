package ro.dunare.widget

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Actualizare automată a aplicației:
 * - verifică o dată pe oră dacă pe GitHub e o versiune nouă (version.txt din Release "latest");
 * - dacă e, descarcă APK-ul în fundal;
 * - afișează o notificare: o atingere deschide ecranul de instalare Android (confirmarea e obligatorie pe Android).
 */
object AppUpdater {
    private const val VERSION_URL = "https://github.com/Caviarfishing/caviar/releases/download/android/version.txt"
    private const val PREFS = "updater"
    private const val CHANNEL = "app_update"
    private const val NOTIF_ID = 4711
    private const val HOUR = 60 * 60_000L

    fun currentCode(ctx: Context): Int = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else pi.versionCode
    }.getOrDefault(0)

    private fun apkFile(ctx: Context) = File(File(ctx.cacheDir, "update").apply { mkdirs() }, "CaviarWeather.apk")

    /** Rulează din worker-ul de fundal. Nu face nimic dacă a verificat în ultima oră. */
    fun checkHourly(ctx: Context) = check(ctx, HOUR - 5 * 60_000L)

    /** Verifică dacă a trecut cel puțin [minIntervalMs] de la ultima verificare. */
    fun check(ctx: Context, minIntervalMs: Long) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - p.getLong("last", 0L) < minIntervalMs) return
        p.edit().putLong("last", now).apply()
        runCatching {
            val latest = download(VERSION_URL).toString(Charsets.UTF_8).trim().toInt()
            val cur = currentCode(ctx)
            val f = apkFile(ctx)
            if (latest <= cur) { f.delete(); cancel(ctx); return }
            if (!(f.exists() && p.getInt("apk_code", 0) == latest)) {
                val tmp = File(f.parentFile, "dl.tmp")
                tmp.writeBytes(download(RemoteConfig.APK_URL))
                if (tmp.length() < 500_000) { tmp.delete(); return }
                tmp.renameTo(f)
                p.edit().putInt("apk_code", latest).apply()
            }
            notifyReady(ctx)
        }
    }

    private fun download(url: String): ByteArray {
        var u = URL(url)
        repeat(5) {
            val c = (u.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false; connectTimeout = 20_000; readTimeout = 60_000
                setRequestProperty("User-Agent", "CaviarWeather")
            }
            when (c.responseCode) {
                in 300..399 -> { u = URL(u, c.getHeaderField("Location")); c.disconnect() }
                200 -> return c.inputStream.use { it.readBytes() }
                else -> { c.disconnect(); error("HTTP ${c.responseCode}") }
            }
        }
        error("prea multe redirecționări")
    }

    fun installIntent(ctx: Context): Intent? {
        val f = apkFile(ctx)
        if (!f.exists()) return null
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Dacă actualizarea e deja descărcată, deschide direct instalarea (folosit la deschiderea aplicației). */
    fun pendingUpdateReady(ctx: Context): Boolean {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return apkFile(ctx).exists() && p.getInt("apk_code", 0) > currentCode(ctx)
    }

    private fun notifyReady(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Actualizări aplicație", NotificationManager.IMPORTANCE_DEFAULT))
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val intent = installIntent(ctx) ?: return
        val pi = PendingIntent.getActivity(ctx, 7, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(ctx, CHANNEL) else android.app.Notification.Builder(ctx)
        val n = b.setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Versiune nouă Caviar Weather")
            .setContentText("Atinge pentru instalare")
            .setContentIntent(pi).setAutoCancel(true).build()
        nm.notify(NOTIF_ID, n)
    }

    private fun cancel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
    }
}
