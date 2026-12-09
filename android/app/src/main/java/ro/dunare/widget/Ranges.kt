package ro.dunare.widget

import android.content.Context
import org.json.JSONObject
import java.text.Normalizer

/** Minimul / maximul istoric al fiecărei stații AFDJ (același fișier ca la ceasul Garmin). */
object Ranges {
    private const val URL = "https://caviarfishing.github.io/caviar/data/garmin.json"
    private const val PREFS = "ranges"

    fun key(name: String?): String =
        Normalizer.normalize(name ?: "", Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase().trim()

    fun fetch(ctx: Context) {
        runCatching {
            val j = JSONObject(DataSource.get(URL))
            val arr = j.getJSONArray("s")
            val e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val r = o.optJSONArray("r") ?: continue
                e.putString(key(o.optString("n")), "${r.getInt(0)},${r.getInt(1)}")
            }
            e.apply()
        }
    }

    fun get(ctx: Context, station: String?): Pair<Int, Int>? {
        val v = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key(station), null) ?: return null
        val p = v.split(",")
        return runCatching { p[0].toInt() to p[1].toInt() }.getOrNull()
    }
}
