package ro.dunare.widget

import android.content.Context
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt

object Repo {
    private const val PREFS = "data"

    fun load(ctx: Context): Snapshot? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("snap", null)
            ?.let { runCatching { Snapshot.fromJson(it) }.getOrNull() }

    private fun save(ctx: Context, s: Snapshot) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("snap", s.toJson()).apply()
    }

    fun lastAttempt(ctx: Context): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("attempt", 0L)

    fun loadSaved(ctx: Context): List<Snapshot> =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("saved", null)?.let { s ->
            runCatching {
                val a = org.json.JSONArray(s)
                (0 until a.length()).map { Snapshot.fromJson(a.getString(it)) }
            }.getOrNull()
        } ?: emptyList()

    /** Descarcă totul pentru locația ta și pentru locațiile salvate. Rulează pe fir de fundal. */
    @Synchronized
    fun refresh(ctx: Context, freshLocation: Boolean, useGps: Boolean = false): Snapshot {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("attempt", System.currentTimeMillis()).apply()
        DataSource.cache = mutableMapOf()
        RemoteConfig.fetch(ctx)
        RemoteConfig.get(ctx).let { Fishing.veryGood = it.veryGood; Fishing.good = it.good }
        try {
            val old = load(ctx)
            val active: SavedPlace? = if (useGps) null else Places.active(ctx)
            val main = if (active != null) {
                build(Place(active.lat, active.lon, 0L, true), active.name, old)
            } else {
                val place = LocationHelper.best(ctx, freshLocation)
                val placeName = if (place.gps) LocationHelper.placeName(ctx, place.lat, place.lon) ?: old?.placeName
                                else "Tulcea (fără GPS)"
                build(place, placeName, old)
            }
            save(ctx, main)

            val oldSaved = loadSaved(ctx).associateBy { it.placeName }
            val saved = Places.load(ctx).map { sp ->
                if (active != null && sp.name == active.name) main
                else build(Place(sp.lat, sp.lon, 0L, true), sp.name, oldSaved[sp.name])
            }
            val arr = org.json.JSONArray()
            saved.forEach { arr.put(it.toJson()) }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("saved", arr.toString()).apply()
            return main
        } finally {
            DataSource.cache = null
        }
    }

    /** Toate datele pentru un singur loc. */
    private fun build(place: Place, placeName: String?, old: Snapshot?): Snapshot {
        val errors = mutableListOf<String>()

        // --- Dunăre ---
        val gauge = DataSource.gaugeFor(place.lat, place.lon)
        val afdjRows = runCatching { DataSource.fetchAfdjAll() }
            .onFailure { errors += "AFDJ cote: ${it.message}" }.getOrNull()
        val afdj = afdjRows?.let { rows ->
            DataSource.findRow(rows, gauge.name)
                ?: DataSource.GAUGES.sortedBy { DataSource.distKm(place.lat, place.lon, it.lat, it.lon) }
                    .firstNotNullOfOrNull { DataSource.findRow(rows, it.name) }
        }
        if (afdjRows != null && afdj == null) errors += "AFDJ: stația ${gauge.name} lipsește din tabel"

        val discharge = runCatching { DataSource.fetchDischarge(gauge.lat, gauge.lon) }
            .onFailure { errors += "Prognoză debit: ${it.message}" }.getOrNull() ?: emptyMap()
        val rss = runCatching { DataSource.fetchRss() }
            .onFailure { errors += "Avize AFDJ: ${it.message}" }.getOrNull()

        // --- Vreme ---
        val anm = runCatching { Weather.fetchAnm(place.lat, place.lon) }
            .onFailure { errors += "ANM: ${it.message}" }.getOrNull()
        val models = Weather.fetchModels(place.lat, place.lon, errors)

        if (afdj == null && anm == null && models.isEmpty()) {
            // Fără internet: păstrăm datele vechi
            return old?.copy(errors = errors) ?: emptySnapshot(errors).copy(placeName = placeName)
        }

        val today = LocalDate.now(Weather.ZONE)
        val now = Weather.now(models)
        val obs = anm?.second
        val dp24 = Weather.pressureDelta24h(models, LocalDateTime.now(Weather.ZONE))
            ?: when {   // fallback pe tendința anunțată de ANM
                obs?.pressureTrend?.contains("cre", true) == true -> 3.0
                obs?.pressureTrend?.contains("sca", true) == true -> -2.0
                obs?.pressureTrend != null -> 0.0
                else -> null
            }

        // Valorile "acum": măsurătoarea ANM când există, altfel media modelelor
        val airTemp = obs?.temp ?: now.temp.mean
        val pressureNow = obs?.pressure ?: now.pres.mean
        val windNow = obs?.wind ?: now.wind.mean
        val windDirNow = obs?.dir ?: now.dir
        val nowNames = buildList {
            if (anm != null) add("ANM ${anm.first} (măsurat)")
            addAll(now.names)
        }

        val waterTemp = afdj?.temp ?: obs?.waterTemp

        // --- Zile ---
        val yesterday = Weather.daily(models, today.minusDays(1))
        val wDays = (0..5).map { Weather.daily(models, today.plusDays(it.toLong())) }
        fun trendFor(date: LocalDate): Int? {
            val q = discharge[date.toString()] ?: return null
            val p = discharge[date.minusDays(1).toString()] ?: return null
            val pct = (q - p) / p
            return when { pct > 0.015 -> 1; pct < -0.015 -> -1; else -> 0 }
        }

        // --- Turbiditate ---
        val tenDaysAgo = System.currentTimeMillis() - 10L * 86_400_000
        val hit = rss?.firstOrNull { item ->
            (item.time == null || item.time > tenDaysAgo) &&
                DataSource.TURBIDITY_WORDS.any { w -> DataSource.norm(item.title + " " + item.text).contains(w) }
        }
        val q3 = discharge[today.minusDays(3).toString()]
        val q0 = discharge[today.toString()]
        val q2 = discharge[today.plusDays(2).toString()]
        val rise = listOfNotNull(
            if (q3 != null && q0 != null) q0 / q3 - 1 else null,
            if (q0 != null && q2 != null) q2 / q0 - 1 else null
        ).maxOrNull() ?: 0.0
        val rain = (wDays.getOrNull(0)?.precip?.mean ?: 0.0) + (wDays.getOrNull(1)?.precip?.mean ?: 0.0)
        val afdjRise2d = afdj?.let { a -> a.forecast.getOrNull(1)?.let { f -> a.cota?.let { f - it } } }
        // Un singur calcul pentru apa tulbure: același ca la prognoza pe zile (ziua 0)
        val rain0 = wDays.getOrNull(0)?.precip?.mean
        val (p0, t0) = turbRisk(afdj?.variatie, null, rain0, hit != null)
        val (tLevel, tText, tDetail) = when {
            hit != null -> Triple(2, "Raportat de AFDJ · $p0%", hit.title)
            p0 >= 30 -> Triple(1, "$t0 · $p0%", listOfNotNull(
                afdj?.variatie?.takeIf { it >= 6 }?.let { "Apa a crescut cu $it cm" },
                rain0?.takeIf { it >= 10 }?.let { "Ploi de ~${it.roundToInt()} mm" }
            ).joinToString(" · ").ifBlank { "Estimare din nivel și ploi" })
            else -> Triple(0, "$t0 · $p0%", "Nicio sesizare în avizele AFDJ, nivel stabil")
        }

        // --- Pescuit: azi ---
        val fishNow = Fishing.evaluate(
            Fishing.Input(
                waterTemp, pressureNow, dp24, windNow, now.gust.mean,
                windDirNow, now.cat ?: wDays.firstOrNull()?.cat,
                afdj?.variatie?.toDouble(), tLevel
            )
        )

        // --- Pescuit: următoarele zile (temperatura apei urmează încet aerul) ---
        val baseAir = wDays.firstOrNull()?.let { avg(it.tMax.mean, it.tMin.mean) }
        var prevPres = yesterday.pres.mean
        // Prognoza oficială AFDJ a nivelului: forecast[0] = +24h (mâine) ... forecast[4] = +120h
        fun afdjLevel(idx: Int): Int? = if (idx == 0) afdj?.cota else afdj?.forecast?.getOrNull(idx - 1)
        val days = wDays.mapIndexed { idx, d ->
            val date = today.plusDays(idx.toLong())
            val lvl = afdjLevel(idx)
            val lvlPrev = if (idx > 0) afdjLevel(idx - 1) else null
            val afdjDelta = if (lvl != null && lvlPrev != null) lvl - lvlPrev else null
            val trend = afdjDelta?.let { if (it >= 2) 1 else if (it <= -2) -1 else 0 } ?: trendFor(date)
            val air = avg(d.tMax.mean, d.tMin.mean)
            val wt = waterTemp?.let { w ->
                if (baseAir != null && air != null) (w + 0.2 * (air - baseAir)).coerceAtLeast(0.0) else w
            }
            val dp = if (d.pres.mean != null && prevPres != null) d.pres.mean - prevPres!! else null
            prevPres = d.pres.mean
            // Probabilitatea de apă murdară: creștere bruscă de nivel, ploi, avize AFDJ
            val l2 = if (idx > 1) afdjLevel(idx - 2) else null
            val rise1 = if (idx == 0) afdj?.variatie else afdjDelta
            val rise2 = if (lvl != null && l2 != null) lvl - l2 else null
            val reported = tLevel == 2 && idx <= 1
            val (tPct, tTxt) = turbRisk(rise1, rise2, d.precip.mean, reported)
            val tDay = if (reported) 2 else if (tPct >= 30) 1 else 0
            val score = if (idx == 0) fishNow.score else Fishing.evaluate(
                Fishing.Input(
                    wt, d.pres.mean, dp, d.wind.mean, d.gust.mean, d.dir, d.cat,
                    afdjDelta?.toDouble() ?: trend?.let { it * 5.0 }, tDay
                )
            ).score
            DayForecast(
                date.toString(), d.tMax.mean, d.tMin.mean, d.pres.mean, d.wind.mean, d.gust.mean,
                d.dir, d.precip.mean, d.cat, d.n, d.tMax.spread, discharge[date.toString()],
                if (idx == 0 && afdj?.variatie != null) afdj.variatie.coerceIn(-1, 1) else trend,
                score, lvl, tPct, tTxt
            )
        }

        val snap = Snapshot(
            updatedAt = System.currentTimeMillis(),
            placeName = placeName, lat = place.lat, lon = place.lon, locationTime = place.time.takeIf { it > 0 },
            station = afdj?.station, cota = afdj?.cota, variatie = afdj?.variatie,
            waterTemp = waterTemp, measuredDate = afdj?.date,
            anmStation = anm?.first, anmTime = obs?.time, pressureTrendText = obs?.pressureTrend, sky = obs?.sky,
            airTemp = airTemp, pressureNow = pressureNow, windNow = windNow, gustNow = now.gust.mean,
            windDirNow = windDirNow, conditionNow = now.cat ?: wDays.firstOrNull()?.cat,
            nowSources = nowNames, tempSpreadNow = now.temp.spread, pressureSpreadNow = now.pres.spread,
            turbidityLevel = tLevel, turbidityText = tText, turbidityDetail = tDetail,
            fishScore = fishNow.score, fishReasons = fishNow.reasons,
            days = days, errors = errors
        )
        return snap
    }

    /** Probabilitate (%) de apă tulbure pentru o zi. */
    fun turbRisk(rise1: Int?, rise2: Int?, rain: Double?, reported: Boolean): Pair<Int, String> {
        if (reported) return 90 to "Raportat de AFDJ"
        var p = 5
        if (rise1 != null) p += when { rise1 >= 20 -> 55; rise1 >= 12 -> 35; rise1 >= 6 -> 15; else -> 0 }
        if (rise2 != null && rise2 >= 30) p += 20
        if (rain != null) p += when { rain >= 20 -> 25; rain >= 10 -> 12; else -> 0 }
        p = p.coerceAtMost(95)
        return p to when { p >= 60 -> "Probabil apă tulbure"; p >= 30 -> "Posibil apă tulbure"; else -> "Apă probabil curată" }
    }

    private fun avg(a: Double?, b: Double?): Double? = if (a != null && b != null) (a + b) / 2 else a ?: b

    private fun emptySnapshot(errors: List<String>) = Snapshot(
        System.currentTimeMillis(), null, null, null, null, null, null, null, null, null,
        null, null, null, null, null, null, null, null, null, null, emptyList(), null, null,
        0, "–", "", null, emptyList(), emptyList(), errors
    )
}
