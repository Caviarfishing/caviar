package ro.dunare.widget

import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Vremea pentru Tulcea:
 *  - ACUM: măsurătoarea reală a stației meteo ANM Tulcea (cea mai exactă);
 *  - PROGNOZĂ 5 zile: media a 5 modele oficiale (ECMWF, DWD ICON, NOAA GFS,
 *    Météo-France, MET Norway). ANM nu publică prognoză pe ore într-un format public.
 */
object Weather {
    val ZONE: ZoneId = ZoneId.of("Europe/Bucharest")

    data class Hour(
        val time: LocalDateTime, val temp: Double?, val pres: Double?, val wind: Double?,
        val dir: Double?, val gust: Double?, val precip: Double?, val cat: Int?
    )

    class Series(val name: String, val hours: List<Hour>)

    data class Obs(            // observație ANM
        val temp: Double?, val pressure: Double?, val pressureTrend: String?,
        val wind: Double?, val dir: Int?, val sky: String?, val waterTemp: Double?, val time: String?
    )

    // ---------- Open-Meteo: câte un apel pe model, ca un model căzut să nu le strice pe celelalte ----------

    private val OM_MODELS = listOf(
        "ECMWF" to listOf("ecmwf_ifs025", "ecmwf_ifs"),
        "DWD ICON" to listOf("icon_seamless"),
        "NOAA GFS" to listOf("gfs_seamless"),
        "Météo-France" to listOf("meteofrance_seamless", "arpege_seamless")
    )

    fun fetchModels(lat: Double, lon: Double, errors: MutableList<String>): List<Series> {
        val out = mutableListOf<Series>()
        for ((name, ids) in OM_MODELS) {
            var ok = false
            for (id in ids) {
                val r = runCatching { fetchOpenMeteo(name, id, lat, lon) }
                if (r.isSuccess && r.getOrThrow().hours.any { it.temp != null }) {
                    out += r.getOrThrow(); ok = true; break
                }
            }
            if (!ok) errors += "$name: indisponibil"
        }
        runCatching { fetchMetNo(lat, lon) }
            .onSuccess { out += it }
            .onFailure { errors += "MET Norway: ${it.message}" }
        return out
    }

    private fun fetchOpenMeteo(name: String, model: String, lat: Double, lon: Double): Series {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&hourly=temperature_2m,pressure_msl,wind_speed_10m,wind_direction_10m,wind_gusts_10m,precipitation,weather_code" +
            "&models=$model&timezone=Europe%2FBucharest&past_days=1&forecast_days=6&wind_speed_unit=kmh"
        val h = JSONObject(DataSource.get(url)).getJSONObject("hourly")
        val t = h.getJSONArray("time")
        fun col(k: String) = h.optJSONArray(k)
        val temp = col("temperature_2m"); val pres = col("pressure_msl"); val ws = col("wind_speed_10m")
        val wd = col("wind_direction_10m"); val wg = col("wind_gusts_10m"); val pr = col("precipitation")
        val wc = col("weather_code")
        fun v(a: org.json.JSONArray?, i: Int): Double? =
            if (a == null || a.isNull(i)) null else a.optDouble(i).takeIf { !it.isNaN() }
        val hours = (0 until t.length()).map { i ->
            Hour(
                LocalDateTime.parse(t.getString(i)), v(temp, i), v(pres, i), v(ws, i), v(wd, i),
                v(wg, i), v(pr, i), v(wc, i)?.let { wmoCat(it.toInt()) }
            )
        }
        return Series(name, hours)
    }

    private fun fetchMetNo(lat: Double, lon: Double): Series {
        val url = "https://api.met.no/weatherapi/locationforecast/2.0/complete?lat=${"%.4f".format(java.util.Locale.US, lat)}&lon=${"%.4f".format(java.util.Locale.US, lon)}"
        val ts = JSONObject(DataSource.get(url)).getJSONObject("properties").getJSONArray("timeseries")
        val hours = mutableListOf<Hour>()
        for (i in 0 until ts.length()) {
            val e = ts.getJSONObject(i)
            val time = OffsetDateTime.parse(e.getString("time")).atZoneSameInstant(ZONE).toLocalDateTime()
            val data = e.getJSONObject("data")
            val d = data.getJSONObject("instant").getJSONObject("details")
            fun dd(k: String) = if (d.has(k)) d.optDouble(k).takeIf { !it.isNaN() } else null
            val n1 = data.optJSONObject("next_1_hours")
            val n = n1 ?: data.optJSONObject("next_6_hours")
            val precip = n?.optJSONObject("details")?.optDouble("precipitation_amount")?.takeIf { !it.isNaN() }
            val sym = n?.optJSONObject("summary")?.optString("symbol_code")
            hours += Hour(
                time, dd("air_temperature"), dd("air_pressure_at_sea_level"),
                dd("wind_speed")?.times(3.6), dd("wind_from_direction"),
                dd("wind_speed_of_gust")?.times(3.6), precip,
                sym?.let { metCat(it) }
            )
        }
        return Series("MET Norway", hours)
    }

    // ---------- ANM: observația stației Tulcea ----------

    /** Cea mai apropiată stație ANM de locația ta (Tulcea, Sulina, Sf. Gheorghe, Jurilovca...). */
    fun fetchAnm(lat: Double, lon: Double): Pair<String, Obs> {
        val j = JSONObject(DataSource.get("https://www.meteoromania.ro/wp-json/meteoapi/v2/starea-vremii"))
        val f = j.getJSONArray("features")
        var best: JSONObject? = null; var bestD = Double.MAX_VALUE
        for (i in 0 until f.length()) {
            val feat = f.getJSONObject(i)
            val c = feat.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            // coordonate Web Mercator (EPSG:3857) -> grade
            val x = c.optString(0).toDoubleOrNull() ?: continue
            val y = c.optString(1).toDoubleOrNull() ?: continue
            val sLon = Math.toDegrees(x / 6378137.0)
            val sLat = Math.toDegrees(2 * Math.atan(Math.exp(y / 6378137.0)) - Math.PI / 2)
            val d = DataSource.distKm(lat, lon, sLat, sLon)
            if (d < bestD) { bestD = d; best = feat.getJSONObject("properties") }
        }
        val p = best ?: throw java.io.IOException("nicio stație ANM")
        if (bestD > 60) throw java.io.IOException("cea mai apropiată stație ANM e la ${bestD.roundToInt()} km")
        fun num(s: String?) = s?.let { Regex("-?\\d+([.,]\\d+)?").find(it)?.value?.replace(',', '.')?.toDoubleOrNull() }
        val presTxt = p.optString("presiunetext")
        val vant = p.optString("vant")                      // "6.5 m/s, directia : NNE"
        val dirTxt = Regex("directia\\s*:\\s*([A-Za-z]+)").find(vant)?.groupValues?.get(1)
        val name = p.optString("nume").lowercase().replaceFirstChar { it.uppercase() }
        return name to Obs(
            temp = num(p.optString("tempe")),
            pressure = num(presTxt),
            pressureTrend = presTxt.substringAfter(",", "").trim().ifEmpty { null },
            wind = num(vant)?.times(3.6),
            dir = dirTxt?.let { compassToDeg(it) },
            sky = p.optString("nebulozitate").takeIf { it.isNotEmpty() && it != "indisponibil" },
            waterTemp = num(p.optString("tempapa")),
            time = p.optString("actualizat").replace("&nbsp;", " ")
        )
    }

    // ---------- Medierea ----------

    data class Agg(val mean: Double?, val spread: Double?)

    fun agg(xs: List<Double?>): Agg {
        val v = xs.filterNotNull()
        if (v.isEmpty()) return Agg(null, null)
        return Agg(v.average(), v.max() - v.min())
    }

    /** Media direcțiilor ca vectori (media simplă a lui 350° și 10° ar da 180°, greșit). */
    fun meanDir(dirs: List<Double?>, weights: List<Double?>): Int? {
        var x = 0.0; var y = 0.0; var n = 0
        for (i in dirs.indices) {
            val d = dirs[i] ?: continue
            val w = (weights.getOrNull(i) ?: 1.0).coerceAtLeast(0.1)
            x += w * sin(Math.toRadians(d)); y += w * cos(Math.toRadians(d)); n++
        }
        if (n == 0 || sqrt(x * x + y * y) < 1e-6) return null
        return ((Math.toDegrees(atan2(x, y)) + 360) % 360).roundToInt()
    }

    /** Vot: categoria cea mai frecventă; la egalitate câștigă cea mai severă. */
    fun vote(cats: List<Int?>): Int? =
        cats.filterNotNull().groupingBy { it }.eachCount()
            .maxWithOrNull(compareBy<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })?.key

    data class Day(
        val date: LocalDate, val tMax: Agg, val tMin: Agg, val pres: Agg, val wind: Agg,
        val gust: Agg, val dir: Int?, val precip: Agg, val cat: Int?, val n: Int
    )

    private data class SrcDay(
        val tMax: Double?, val tMin: Double?, val pres: Double?, val wind: Double?,
        val gust: Double?, val dir: Double?, val precip: Double?, val cat: Int?
    )

    fun daily(series: List<Series>, date: LocalDate): Day {
        val perSrc = series.mapNotNull { s ->
            val hs = s.hours.filter { it.time.toLocalDate() == date }
            if (hs.count { it.temp != null } < 4) return@mapNotNull null
            val dayHours = hs.filter { it.time.hour in 7..20 }.ifEmpty { hs }
            val cats = dayHours.mapNotNull { it.cat }
            val cat = when {
                cats.any { it == 8 } -> 8
                cats.count { it in 4..7 } >= 2 -> vote(cats.filter { it in 4..7 })
                else -> vote(cats)
            }
            SrcDay(
                tMax = hs.mapNotNull { it.temp }.maxOrNull(),
                tMin = hs.mapNotNull { it.temp }.minOrNull(),
                pres = hs.mapNotNull { it.pres }.takeIf { it.isNotEmpty() }?.average(),
                wind = hs.mapNotNull { it.wind }.maxOrNull(),
                gust = hs.mapNotNull { it.gust }.maxOrNull(),
                dir = meanDir(hs.map { it.dir }, hs.map { it.wind })?.toDouble(),
                precip = hs.mapNotNull { it.precip }.takeIf { it.isNotEmpty() }?.sum(),
                cat = cat
            )
        }
        return Day(
            date,
            agg(perSrc.map { it.tMax }), agg(perSrc.map { it.tMin }), agg(perSrc.map { it.pres }),
            agg(perSrc.map { it.wind }), agg(perSrc.map { it.gust }),
            meanDir(perSrc.map { it.dir }, perSrc.map { it.wind }),
            agg(perSrc.map { it.precip }), vote(perSrc.map { it.cat }), perSrc.size
        )
    }

    data class Now(
        val temp: Agg, val pres: Agg, val wind: Agg, val gust: Agg, val dir: Int?,
        val cat: Int?, val names: List<String>
    )

    fun now(series: List<Series>): Now {
        val t = LocalDateTime.now(ZONE)
        val picks = series.mapNotNull { s ->
            s.hours.minByOrNull { abs(java.time.Duration.between(it.time, t).toMinutes()) }
                ?.takeIf { abs(java.time.Duration.between(it.time, t).toMinutes()) <= 90 }
                ?.let { s.name to it }
        }
        val h = picks.map { it.second }
        return Now(
            agg(h.map { it.temp }), agg(h.map { it.pres }), agg(h.map { it.wind }), agg(h.map { it.gust }),
            meanDir(h.map { it.dir }, h.map { it.wind }), vote(h.map { it.cat }), picks.map { it.first }
        )
    }

    /** Variația presiunii pe ultimele 24h, mediată pe modelele care au ambele valori. */
    fun pressureDelta24h(series: List<Series>, at: LocalDateTime): Double? {
        val h0 = at.withMinute(0).withSecond(0).withNano(0)
        val h1 = h0.minusHours(24)
        val ds = series.mapNotNull { s ->
            val a = s.hours.firstOrNull { it.time == h0 }?.pres
            val b = s.hours.firstOrNull { it.time == h1 }?.pres
            if (a != null && b != null) a - b else null
        }
        return ds.takeIf { it.isNotEmpty() }?.average()
    }

    // ---------- Categorii de vreme ----------
    // 0 senin, 1 parțial noros, 2 noros, 3 ceață, 4 burniță, 5 ploaie, 6 ninsoare/lapoviță, 7 averse, 8 furtună

    fun wmoCat(c: Int): Int = when (c) {
        0 -> 0; 1, 2 -> 1; 3 -> 2; 45, 48 -> 3
        in 51..57 -> 4; in 61..67 -> 5; in 71..77, 85, 86 -> 6
        in 80..82 -> 7; in 95..99 -> 8
        else -> 2
    }

    fun metCat(sym: String): Int {
        val s = sym.substringBefore('_')
        return when {
            "thunder" in s -> 8
            "snow" in s || "sleet" in s -> 6
            "showers" in s -> 7
            s.startsWith("lightrain") -> 4
            "rain" in s -> 5
            s == "fog" -> 3
            s == "cloudy" -> 2
            s == "partlycloudy" || s == "fair" -> 1
            s == "clearsky" -> 0
            else -> 2
        }
    }

    private val COMPASS = listOf(
        "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
        "S", "SSV", "SV", "VSV", "V", "VNV", "NV", "NNV"
    )

    fun compassToDeg(s: String): Int? {
        val k = s.uppercase().replace('W', 'V')
        val i = COMPASS.indexOf(k)
        return if (i < 0) null else (i * 22.5).roundToInt()
    }

    fun degToCompass(d: Int): String = COMPASS[(((d % 360) + 360) % 360 / 22.5).roundToInt() % 16]

    val DAY_FMT: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
}
