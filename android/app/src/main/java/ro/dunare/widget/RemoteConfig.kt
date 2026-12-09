package ro.dunare.widget

import android.content.Context
import android.graphics.Color
import org.json.JSONObject

/**
 * Setări modificabile online, fără reinstalare: culori, texte, anunț, praguri, ultima versiune.
 * Fișierul config.json stă în proiectul GitHub (public) și se poate edita direct pe GitHub.
 */
data class AppConfig(
    val navy: Int, val gold: Int,
    val releaseTitle: String, val releaseSubtitle: String,
    val announcement: String,
    val veryGood: Int, val good: Int,
    val latestVersion: Int, val latestNotes: String
)

object RemoteConfig {
    const val URL = "https://raw.githubusercontent.com/Caviarfishing/pescuim-in-delta/main/config.json"
    const val APK_URL = "https://github.com/Caviarfishing/caviar/releases/download/android/CaviarWeather.apk"
    private const val PREFS = "config"

    fun fetch(ctx: Context) {
        runCatching {
            val body = DataSource.get(URL)
            JSONObject(body) // validare
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("json", body).apply()
        }
    }

    fun get(ctx: Context): AppConfig {
        val o = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("json", null)
            ?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        fun color(k: String, def: String) = runCatching { Color.parseColor(o.optString(k, def)) }.getOrDefault(Color.parseColor(def))
        return AppConfig(
            navy = color("culoare_albastru", "#0F2236"),
            gold = color("culoare_auriu", "#C9A04B"),
            releaseTitle = o.optString("banner_titlu", "Nu uita să eliberezi peștii mari"),
            releaseSubtitle = o.optString("banner_subtitlu", "Hook te premiază"),
            announcement = o.optString("anunt", ""),
            veryGood = o.optInt("prag_foarte_bune", 70),
            good = o.optInt("prag_bune", 45),
            latestVersion = o.optInt("ultima_versiune", 0),
            latestNotes = o.optString("noutati", "")
        )
    }
}
