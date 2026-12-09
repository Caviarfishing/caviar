package ro.dunare.widget

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/**
 * Statistici anonime (fără date personale): câte instalări și câți utilizatori pe zi.
 * Numără doar: prima pornire a aplicației și o deschidere pe zi pentru fiecare telefon.
 */
object Stats {
    private const val BASE = "https://abacus.jasoncameron.dev/hit/caviarweather-ro/"
    private const val PREFS = "stats"

    private fun hit(key: String) = runCatching {
        val c = (URL(BASE + key).openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 8000 }
        c.responseCode; c.disconnect()
    }.isSuccess

    fun ping(ctx: Context) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.getBoolean("installed", false) && hit("android-instalari")) p.edit().putBoolean("installed", true).apply()
        val today = LocalDate.now(Weather.ZONE).toString().replace("-", "")
        if (p.getString("day", "") != today && hit("android-zi-$today")) p.edit().putString("day", today).apply()
    }
}
