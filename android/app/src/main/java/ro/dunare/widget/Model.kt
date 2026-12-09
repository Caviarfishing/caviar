package ro.dunare.widget

import org.json.JSONArray
import org.json.JSONObject

/** O zi de prognoză, deja mediată din toate sursele meteo disponibile. */
data class DayForecast(
    val date: String,              // yyyy-MM-dd
    val tMax: Double?, val tMin: Double?,
    val pressure: Double?,         // hPa, medie zilnică la nivelul mării
    val windMax: Double?,          // km/h
    val gustMax: Double?,          // km/h
    val windDir: Int?,             // grade, direcția DIN care bate
    val precip: Double?,           // mm
    val condition: Int?,           // categorie (vezi Fmt.condName)
    val sources: Int,              // câte surse au intrat în medie
    val tSpread: Double?,          // diferența max-min între surse la temperatura maximă
    val discharge: Double?,        // m³/s (GloFAS)
    val levelTrend: Int?,          // -1 scade, 0 staționar, +1 crește
    val fishScore: Int?,           // 0..100
    val levelCm: Int? = null,      // nivelul prognozat de AFDJ pentru acea zi (cm)
    val turbPct: Int? = null,      // probabilitatea de apă murdară (%)
    val turbText: String? = null
)

data class Snapshot(
    val updatedAt: Long,
    // Locația
    val placeName: String?, val lat: Double?, val lon: Double?, val locationTime: Long?,
    // Dunăre (AFDJ)
    val station: String?, val cota: Int?, val variatie: Int?, val waterTemp: Double?, val measuredDate: String?,
    // Vreme acum
    val anmStation: String?, val anmTime: String?, val pressureTrendText: String?, val sky: String?,
    val airTemp: Double?, val pressureNow: Double?, val windNow: Double?, val gustNow: Double?,
    val windDirNow: Int?, val conditionNow: Int?,
    val nowSources: List<String>, val tempSpreadNow: Double?, val pressureSpreadNow: Double?,
    // Turbiditate
    val turbidityLevel: Int,       // 0 nimic, 1 posibil (estimare), 2 raportat
    val turbidityText: String, val turbidityDetail: String,
    // Pescuit crap
    val fishScore: Int?, val fishReasons: List<String>,
    val days: List<DayForecast>,
    val errors: List<String>
) {
    fun toJson(): String {
        val o = JSONObject()
        o.put("updatedAt", updatedAt)
        o.n("placeName", placeName); o.n("lat", lat); o.n("lon", lon); o.n("locationTime", locationTime)
        o.n("station", station); o.n("cota", cota); o.n("variatie", variatie)
        o.n("waterTemp", waterTemp); o.n("measuredDate", measuredDate)
        o.n("anmStation", anmStation); o.n("anmTime", anmTime)
        o.n("pressureTrendText", pressureTrendText); o.n("sky", sky)
        o.n("airTemp", airTemp); o.n("pressureNow", pressureNow); o.n("windNow", windNow)
        o.n("gustNow", gustNow); o.n("windDirNow", windDirNow); o.n("conditionNow", conditionNow)
        o.put("nowSources", JSONArray(nowSources))
        o.n("tempSpreadNow", tempSpreadNow); o.n("pressureSpreadNow", pressureSpreadNow)
        o.put("turbidityLevel", turbidityLevel)
        o.put("turbidityText", turbidityText); o.put("turbidityDetail", turbidityDetail)
        o.n("fishScore", fishScore); o.put("fishReasons", JSONArray(fishReasons))
        val arr = JSONArray()
        days.forEach { d ->
            val j = JSONObject()
            j.put("date", d.date)
            j.n("tMax", d.tMax); j.n("tMin", d.tMin); j.n("pressure", d.pressure)
            j.n("windMax", d.windMax); j.n("gustMax", d.gustMax); j.n("windDir", d.windDir)
            j.n("precip", d.precip); j.n("condition", d.condition); j.put("sources", d.sources)
            j.n("tSpread", d.tSpread); j.n("discharge", d.discharge); j.n("levelTrend", d.levelTrend)
            j.n("fishScore", d.fishScore); j.n("levelCm", d.levelCm); j.n("turbPct", d.turbPct); j.n("turbText", d.turbText)
            arr.put(j)
        }
        o.put("days", arr)
        o.put("errors", JSONArray(errors))
        return o.toString()
    }

    companion object {
        fun fromJson(s: String): Snapshot {
            val o = JSONObject(s)
            val days = mutableListOf<DayForecast>()
            val arr = o.optJSONArray("days") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val j = arr.getJSONObject(i)
                days += DayForecast(
                    j.getString("date"), j.d("tMax"), j.d("tMin"), j.d("pressure"),
                    j.d("windMax"), j.d("gustMax"), j.i("windDir"), j.d("precip"),
                    j.i("condition"), j.optInt("sources"), j.d("tSpread"),
                    j.d("discharge"), j.i("levelTrend"), j.i("fishScore"), j.i("levelCm"),
                    j.i("turbPct"), j.s("turbText")
                )
            }
            return Snapshot(
                o.getLong("updatedAt"),
                o.s("placeName"), o.d("lat"), o.d("lon"), o.l("locationTime"),
                o.s("station"), o.i("cota"), o.i("variatie"), o.d("waterTemp"), o.s("measuredDate"),
                o.s("anmStation"), o.s("anmTime"), o.s("pressureTrendText"), o.s("sky"),
                o.d("airTemp"), o.d("pressureNow"), o.d("windNow"), o.d("gustNow"),
                o.i("windDirNow"), o.i("conditionNow"),
                o.optJSONArray("nowSources").strings(), o.d("tempSpreadNow"), o.d("pressureSpreadNow"),
                o.optInt("turbidityLevel"), o.optString("turbidityText"), o.optString("turbidityDetail"),
                o.i("fishScore"), o.optJSONArray("fishReasons").strings(),
                days, o.optJSONArray("errors").strings()
            )
        }
    }
}

private fun JSONObject.n(k: String, v: Any?) { put(k, v ?: JSONObject.NULL) }
private fun JSONObject.d(k: String): Double? =
    if (!has(k) || isNull(k)) null else optDouble(k).takeIf { !it.isNaN() }
private fun JSONObject.i(k: String): Int? = if (!has(k) || isNull(k)) null else optInt(k)
private fun JSONObject.l(k: String): Long? = if (!has(k) || isNull(k)) null else optLong(k)
private fun JSONObject.s(k: String): String? = if (!has(k) || isNull(k)) null else optString(k)
private fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { optString(it) }
