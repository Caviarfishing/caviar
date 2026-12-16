package ro.caviar.afumatoare

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Scrie programul direct în Sonoff (regulile „Auto” ale THR320D), ca afumătoarea să meargă
 * singură chiar dacă telefonul se închide, rămâne fără baterie sau pierde internetul.
 *
 * Fiecare etapă devine o regulă cu interval orar: „peste MAX → oprește, sub MIN → pornește”.
 * Ultima regulă are „releu oprit la final”, deci Sonoff-ul oprește singur rezistența când se termină.
 * Regulile tale vechi sunt salvate și puse la loc când programul se termină.
 */
object DeviceProgram {

    private const val BACKUP = "auto_backup"          // regulile tale de dinainte (JSON)
    private const val BACKUP_ENABLED = "auto_backup_en"
    private const val RULES_OK = "device_rules_ok"
    private const val MAX_CHUNK_MIN = 23 * 60          // o regulă acoperă cel mult ~23 de ore

    fun rulesActive(ctx: Context) = Prefs.p(ctx).getBoolean(RULES_OK, false)
    fun hasBackup(ctx: Context) = Prefs.p(ctx).contains(BACKUP)

    /** Regulile pentru etapele rămase, începând cu etapa [idx] care a pornit la [stageStart]. */
    fun buildRules(program: Mode, idx: Int, stageStart: Long): JSONArray {
        val rules = JSONArray()
        var t = stageStart - stageStart % 60_000L
        for (i in idx until program.stages.size) {
            val s = program.stages[i]
            var left = s.minutes
            while (left > 0) {
                val chunk = minOf(left, MAX_CHUNK_MIN)
                val end = t + chunk * 60_000L
                val last = i == program.stages.size - 1 && left == chunk
                rules.put(rule(s, t, end - 60_000L, last))
                t = end
                left -= chunk
            }
        }
        return rules
    }

    private fun rule(s: Stage, from: Long, to: Long, last: Boolean): JSONObject {
        fun hm(ms: Long, tz: TimeZone) = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = tz }.format(ms)
        fun day(ms: Long, tz: TimeZone) = Calendar.getInstance(tz).apply { timeInMillis = ms }
            .get(Calendar.DAY_OF_WEEK) - 1  // 0 = duminică, ca în eWeLink
        val utc = TimeZone.getTimeZone("UTC")
        val local = TimeZone.getDefault()
        return JSONObject()
            .put("enable", true)
            .put("finalStateOfRelay", if (last) "off" else "stay")
            .put("deviceType", "temperature")
            .put("targets", JSONArray()
                .put(JSONObject().put("high", String.format(Locale.US, "%.1f", s.max)).put("reaction", JSONObject().put("switch", "off")))
                .put(JSONObject().put("low", String.format(Locale.US, "%.1f", s.min)).put("reaction", JSONObject().put("switch", "on"))))
            .put("effTime", JSONObject()
                .put("spanType", "range")
                .put("days", JSONArray().put(day(from, utc)))
                .put("from", hm(from, utc))
                .put("to", hm(to, utc))
                .put("daysLocal", JSONArray().put(day(from, local)))
                .put("fromLocal", hm(from, local))
                .put("toLocal", hm(to, local)))
    }

    /** Pune programul în Sonoff. Prima dată salvează regulile existente. Întoarce true dacă a reușit. */
    fun write(ctx: Context, api: Ewelink, deviceId: String, program: Mode, idx: Int, stageStart: Long): Boolean {
        val p = Prefs.p(ctx)
        return try {
            if (!p.contains(BACKUP)) {
                val params = api.params(deviceId)
                p.edit()
                    .putString(BACKUP, (params.optJSONArray("autoControl") ?: JSONArray()).toString())
                    .putInt(BACKUP_ENABLED, params.optInt("autoControlEnabled", 0))
                    .apply()
                Thread.sleep(700)
            }
            api.setParams(deviceId, JSONObject()
                .put("autoControl", buildRules(program, idx, stageStart))
                .put("autoControlEnabled", 1))
            p.edit().putBoolean(RULES_OK, true).apply()
            true
        } catch (e: Exception) {
            p.edit().putBoolean(RULES_OK, false).apply()
            false
        }
    }

    /** Pune la loc regulile tale de dinainte. Întoarce true dacă a reușit (sau nu era nimic de pus la loc). */
    fun restore(ctx: Context, api: Ewelink, deviceId: String): Boolean {
        val p = Prefs.p(ctx)
        val backup = p.getString(BACKUP, null) ?: return true
        return try {
            api.setParams(deviceId, JSONObject()
                .put("autoControl", JSONArray(backup))
                .put("autoControlEnabled", p.getInt(BACKUP_ENABLED, 0)))
            p.edit().remove(BACKUP).remove(BACKUP_ENABLED).putBoolean(RULES_OK, false).apply()
            true
        } catch (e: Exception) {
            false
        }
    }
}
