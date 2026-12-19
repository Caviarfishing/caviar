package ro.dunare.widget

import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.roundToInt

/** Surse pentru Dunăre: AFDJ (cotă, temperatura apei, avize) + GloFAS (prognoză debit). */
object DataSource {
    // Implicit (fără GPS): Tulcea, portul
    const val DEFAULT_LAT = 45.18
    const val DEFAULT_LON = 28.80

    /** Stațiile hidrometrice AFDJ de pe Dunărea de Jos (coordonate aproximative). */
    data class Gauge(val name: String, val lat: Double, val lon: Double)
    val GAUGES = listOf(
        Gauge("Tulcea", 45.18, 28.80), Gauge("Sulina", 45.155, 29.65), Gauge("Isaccea", 45.27, 28.46), Gauge("Galati", 45.43, 28.05),
        Gauge("Braila", 45.27, 27.98), Gauge("Harsova", 44.69, 27.95), Gauge("Cernavoda", 44.34, 28.03),
        Gauge("Calarasi", 44.20, 27.33), Gauge("Oltenita", 44.08, 26.64), Gauge("Giurgiu", 43.89, 25.97),
        Gauge("Zimnicea", 43.65, 25.37), Gauge("Turnu Magurele", 43.75, 24.87), Gauge("Corabia", 43.77, 24.50),
        Gauge("Calafat", 43.99, 22.93), Gauge("Vadu Oii", 44.43, 28.10), Gauge("Macin", 45.25, 28.13),
        Gauge("Bechet", 43.78, 23.96), Gauge("Rast", 43.89, 23.29), Gauge("Cetate", 44.10, 23.05),
        Gauge("Gruia", 44.27, 22.71), Gauge("Drobeta Turnu Severin", 44.63, 22.66), Gauge("Orsova", 44.72, 22.40),
        Gauge("Drencova", 44.67, 21.78), Gauge("Moldova Veche", 44.72, 21.63), Gauge("Bazias", 44.81, 21.38)
    )

    /** În Deltă cota de referință e Tulcea; în rest, cea mai apropiată stație AFDJ. */
    fun gaugeFor(lat: Double, lon: Double): Gauge {
        // localitate aleasă chiar la o stație AFDJ (ex. din lista „Localități de pe Dunăre”): cota acelei stații
        GAUGES.minBy { distKm(lat, lon, it.lat, it.lon) }.let { if (distKm(lat, lon, it.lat, it.lon) < 4.0) return it }
        val inDelta = lat in 44.7..45.6 && lon >= 28.65
        if (inDelta) return GAUGES[0]   // în Deltă: Tulcea
        return GAUGES.filter { it.name != "Sulina" }.minBy { distKm(lat, lon, it.lat, it.lon) }
    }

    fun distKm(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r = 6371.0
        val dLa = Math.toRadians(la2 - la1); val dLo = Math.toRadians(lo2 - lo1)
        val a = Math.sin(dLa / 2).let { it * it } +
            Math.cos(Math.toRadians(la1)) * Math.cos(Math.toRadians(la2)) * Math.sin(dLo / 2).let { it * it }
        return 2 * r * Math.asin(Math.sqrt(a))
    }

    /** Când nu e null, răspunsurile se refolosesc în aceeași actualizare (mai multe locații). */
    @Volatile var cache: MutableMap<String, String>? = null

    fun get(url: String, ua: String? = null): String {
        cache?.get(url)?.let { return it }
        val body = download(url, ua)
        cache?.put(url, body)
        return body
    }

    private fun download(url: String, ua: String?): String {
        val c = URL(url).openConnection() as HttpURLConnection
        // mai scurt: dacă o sursă nu răspunde pe rețeaua curentă, trecem repede la rezervă
        c.connectTimeout = 8_000
        c.readTimeout = 20_000
        c.instanceFollowRedirects = true
        // MET Norway cere un User-Agent care identifică aplicația
        c.setRequestProperty("User-Agent", ua ?: "CaviarWeather/1.1 (Android; pescuim Delta Dunarii)")
        c.setRequestProperty("Accept-Language", "ro-RO,ro;q=0.9")
        c.setRequestProperty("Accept-Encoding", "identity")
        try {
            val code = c.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            return c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT).trim()

    /** Primul număr dintr-un text: "83 cm" -> 83, "9,8 °C" -> 9.8, "-30" -> -30. */
    private fun num(s: String?): Double? =
        s?.let { Regex("[-+]?\\d+(?:[.,]\\d+)?").find(it)?.value?.replace(",", ".")?.replace("+", "")?.toDoubleOrNull() }

    // ---------------- AFDJ: cotele Dunării ----------------

    data class AfdjRow(
        val station: String, val cota: Int?, val variatie: Int?, val temp: Double?, val date: String?,
        val forecast: List<Int?> = emptyList(),   // nivelul prognozat la +24h, +48h ... +168h (cm)
        val forecastDate: String? = null
    )

    private val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private val HOURS = listOf(24, 48, 72, 96, 120, 144, 168)

    /** Sursa principală: tabelul de pe https://afdj.ro/ro/cotele-dunarii (cel mai actual, cu prognoză). */
    fun fetchAfdjAll(): List<AfdjRow> {
        val html = runCatching { get("https://afdj.ro/ro/cotele-dunarii", BROWSER_UA) }.getOrNull()
        val rows = html?.let { parseAfdjHtml(it) }.orEmpty()
        if (rows.isNotEmpty()) return rows
        // rezervă 1: feed-ul XML
        val xmlRows = runCatching { parseAfdjXml(get("https://afdj.ro/ro/tabel_cotele_dunarii/xml", BROWSER_UA)) }
            .getOrNull().orEmpty()
        if (xmlRows.isNotEmpty()) return xmlRows
        // rezervă 2: copia de pe GitHub (actualizată automat) — merge și pe rețelele Wi-Fi care nu ajung la afdj.ro
        val copy = parseAfdjJson(get("https://caviarfishing.github.io/caviar/data/afdj.json?t=" + System.currentTimeMillis() / 60_000))
        if (copy.isEmpty()) throw IOException("AFDJ nu a returnat date")
        return copy
    }

    /** data/afdj.json scris de fetch.py: [{station,cota,variatie,temp,date,forecast:[...]}] */
    fun parseAfdjJson(json: String): List<AfdjRow> {
        val a = org.json.JSONArray(json)
        fun o2i(o: org.json.JSONObject, k: String): Int? = if (o.isNull(k) || !o.has(k)) null else o.optDouble(k).takeIf { !it.isNaN() }?.roundToInt()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val name = o.optString("station").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val f = o.optJSONArray("forecast")
            AfdjRow(
                station = name, cota = o2i(o, "cota"), variatie = o2i(o, "variatie"),
                temp = if (o.isNull("temp")) null else o.optDouble("temp").takeIf { !it.isNaN() },
                date = o.optString("date").takeIf { it.isNotBlank() && it != "null" },
                forecast = if (f == null) emptyList() else (0 until f.length()).map { j -> if (f.isNull(j)) null else f.optDouble(j).takeIf { !it.isNaN() }?.roundToInt() }
            )
        }
    }

    private fun strip(h: String): String =
        h.replace(Regex("<[^>]+>"), " ").replace("&nbsp;", " ").replace(Regex("\\s+"), " ").trim()

    fun parseAfdjHtml(html: String): List<AfdjRow> {
        val cell = Regex("<td[^>]*?class=\"[^\"]*?views-field-([a-z0-9-]+)[^\"]*\"[^>]*>(.*?)</td>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val out = mutableListOf<AfdjRow>()
        for (tr in html.split(Regex("<tr[\\s>]", RegexOption.IGNORE_CASE)).drop(1)) {
            val m = cell.findAll(tr.substringBefore("</tr>")).associate {
                it.groupValues[1].removePrefix("field-") to strip(it.groupValues[2])
            }
            val name = m["localitatea"]?.takeIf { it.isNotEmpty() } ?: continue
            out += AfdjRow(
                station = name,
                cota = num(m["cota"])?.roundToInt(),
                variatie = num(m["variatia"])?.roundToInt(),
                temp = num(m["temperatura-masurata"]),
                date = m["field-data-actualiz-cote"] ?: m["data-actualiz-cote"],
                forecast = HOURS.map { h -> num(m["tendinta-${h}h"])?.roundToInt() },
                forecastDate = m["data-actualizare-prognoze"]
            )
        }
        return out
    }

    /** Structura reală a XML-ului: <response><item><title><value>Tulcea</value></title><field_cota><value>83</value>... */
    fun parseAfdjXml(xml: String): List<AfdjRow> {
        val p = Xml.newPullParser()
        p.setInput(StringReader(xml))
        val out = mutableListOf<AfdjRow>()
        var cur: MutableMap<String, String>? = null
        var field: String? = null
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    val name = p.name.lowercase(Locale.ROOT)
                    when {
                        name == "item" && p.depth == 2 -> cur = mutableMapOf()
                        p.depth == 3 && cur != null -> field = name
                    }
                }
                XmlPullParser.TEXT -> {
                    val t = p.text?.trim().orEmpty()
                    val f = field; val c = cur
                    if (t.isNotEmpty() && f != null && c != null && !c.containsKey(f)) c[f] = t
                }
                XmlPullParser.END_TAG -> {
                    if (p.depth == 3) field = null
                    if (p.name.equals("item", true) && p.depth == 2) {
                        cur?.let { m ->
                            val name = m["field_localitatea"] ?: m["title"]
                            if (name != null) out += AfdjRow(
                                station = name,
                                cota = num(m["field_cota"])?.roundToInt(),
                                variatie = num(m["field_variatia"])?.roundToInt(),
                                temp = num(m["field_temperatura_masurata"]),
                                date = m["field_field_data_actualiz_cote"]?.take(10),
                                forecast = HOURS.map { h -> num(m["field_tendinta_${h}h"])?.roundToInt() },
                                forecastDate = m["field_data_actualizare_prognoze"]?.take(10)
                            )
                        }
                        cur = null
                    }
                }
            }
            ev = p.next()
        }
        return out
    }

    /** Găsește în feed stația dorită (după nume, fără diacritice). */
    fun findRow(rows: List<AfdjRow>, name: String): AfdjRow? {
        val t = norm(name)
        val first = t.substringBefore(' ')
        return rows.firstOrNull { norm(it.station) == t }
            ?: rows.firstOrNull { norm(it.station).contains(t) }
            ?: rows.firstOrNull { first.length >= 4 && norm(it.station).contains(first) }
    }

    // ---------------- GloFAS (Copernicus) prin Open-Meteo: debitul Dunării ----------------

    /** dată -> debit m³/s, 3 zile în urmă + 7 înainte */
    fun fetchDischarge(lat: Double, lon: Double): Map<String, Double> {
        val url = "https://flood-api.open-meteo.com/v1/flood?latitude=$lat&longitude=$lon" +
            "&daily=river_discharge&past_days=3&forecast_days=7"
        val d = JSONObject(get(url)).getJSONObject("daily")
        val t = d.getJSONArray("time")
        val q = d.getJSONArray("river_discharge")
        val out = linkedMapOf<String, Double>()
        for (i in 0 until t.length()) {
            if (!q.isNull(i)) out[t.getString(i)] = q.getDouble(i)
        }
        return out
    }

    // ---------------- AFDJ: avize către navigatori (RSS) ----------------

    data class RssItem(val title: String, val text: String, val time: Long?)

    fun fetchRss(): List<RssItem> {
        val xml = get("https://www.afdj.ro/ro/rss/harti")
        val p = Xml.newPullParser()
        p.setInput(StringReader(xml))
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US)
        val items = mutableListOf<RssItem>()
        var inItem = false
        var tag: String? = null
        var title = StringBuilder(); var desc = StringBuilder(); var date = StringBuilder()
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    tag = p.name.lowercase(Locale.ROOT)
                    if (tag == "item") {
                        inItem = true; title = StringBuilder(); desc = StringBuilder(); date = StringBuilder()
                    }
                }
                XmlPullParser.TEXT -> if (inItem) when (tag) {
                    "title" -> title.append(p.text)
                    "description" -> desc.append(p.text)
                    "pubdate" -> date.append(p.text)
                }
                XmlPullParser.END_TAG -> {
                    if (p.name.equals("item", true)) {
                        inItem = false
                        val time = runCatching { fmt.parse(date.toString().trim())?.time }.getOrNull()
                        val plain = desc.toString().replace(Regex("<[^>]+>"), " ")
                        items += RssItem(title.toString().trim(), plain, time)
                    }
                    tag = null
                }
            }
            ev = p.next()
        }
        return items
    }

    /** Cuvinte care indică apă murdară / tulbure / poluare în avizele AFDJ. */
    val TURBIDITY_WORDS = listOf(
        "turbid", "tulbur", "murdar", "poluar", "poluant", "aluviun", "plutitoar",
        "deseu", "hidrocarbur", "pata de", "petrol", "motorina", "mortalitate"
    )
}
