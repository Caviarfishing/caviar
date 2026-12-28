package ro.dunare.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class DunareWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { render(ctx, mgr, it) }
        UpdateWorker.schedule(ctx)
        val stale = System.currentTimeMillis() - (Repo.load(ctx)?.updatedAt ?: 0L) > 45 * 60_000L
        val recentlyTried = System.currentTimeMillis() - Repo.lastAttempt(ctx) < 10 * 60_000L
        if (stale && !recentlyTried) UpdateWorker.runNow(ctx)
    }

    override fun onEnabled(ctx: Context) {
        UpdateWorker.schedule(ctx)
        UpdateWorker.runNow(ctx)
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == ACTION_REFRESH) {
            val mgr = AppWidgetManager.getInstance(ctx)
            ids(ctx).forEach { id ->
                val v = RemoteViews(ctx.packageName, R.layout.widget_dunare)
                v.setTextViewText(R.id.w_updated, "se actualizează…")
                mgr.partiallyUpdateAppWidget(id, v)
            }
            UpdateWorker.runNow(ctx)
        }
    }

    companion object {
        /** Valurile din partea de jos a widgetului (aceeași temă ca aplicația și ceasul). */
        private fun wavesBitmap(dens: Float): android.graphics.Bitmap {
            val w = 600; val h = 700
            val b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(b)
            val clip = android.graphics.Path().apply {
                addRoundRect(android.graphics.RectF(2f, 2f, w - 2f, h - 2f), 46f, 46f, android.graphics.Path.Direction.CW)
            }
            c.clipPath(clip)
            WaveBackground.drawWaves(c, 0f, h * 0.84f, w.toFloat(), h.toFloat(), 1.3f, 0.9f)
            return b
        }

        const val ACTION_REFRESH = "ro.dunare.widget.REFRESH"

        private val DAY_IDS = listOf(
            Triple(R.id.d1_name, R.id.d1_val, R.id.d1_fish),
            Triple(R.id.d2_name, R.id.d2_val, R.id.d2_fish),
            Triple(R.id.d3_name, R.id.d3_val, R.id.d3_fish),
            Triple(R.id.d4_name, R.id.d4_val, R.id.d4_fish),
            Triple(R.id.d5_name, R.id.d5_val, R.id.d5_fish)
        )

        private fun ids(ctx: Context): IntArray =
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, DunareWidgetProvider::class.java))

        fun updateAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            ids(ctx).forEach { render(ctx, mgr, it) }
        }

        fun render(ctx: Context, mgr: AppWidgetManager, id: Int) {
            Fmt.loadUnits(ctx)
            val v = RemoteViews(ctx.packageName, R.layout.widget_dunare)
            val s = Repo.load(ctx)

            val open = PendingIntent.getActivity(
                ctx, 0, (ctx.packageManager.getLaunchIntentForPackage(ctx.packageName) ?: Intent(ctx, MainActivity::class.java)),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            v.setOnClickPendingIntent(R.id.w_root, open)
            val refresh = PendingIntent.getBroadcast(
                ctx, 1, Intent(ctx, DunareWidgetProvider::class.java).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            v.setOnClickPendingIntent(R.id.w_refresh, refresh)

            if (s == null) {
                v.setTextViewText(R.id.w_place, "📍 se încarcă…")
                v.setTextViewText(R.id.w_updated, "")
                mgr.updateAppWidget(id, v); return
            }

            v.setTextViewText(R.id.w_place, s.placeName ?: "Locație necunoscută")
            v.setTextViewText(R.id.w_updated, Fmt.time(s.updatedAt))

            // Pescuit
            v.setTextViewText(R.id.w_fish, "Condiții crap: " +
                Fishing.label(s.fishScore).lowercase().replaceFirstChar { it.uppercase() } +
                (s.fishScore?.let { "  ·  $it/100" } ?: ""))
            v.setInt(R.id.w_fish_bar, "setBackgroundColor", Fishing.color(s.fishScore))

            // Dunăre: inelul auriu (bitmap) + variația și apa
            val dens = ctx.resources.displayMetrics.density
            runCatching {
                val r = Ranges.get(ctx, s.station)
                v.setImageViewBitmap(R.id.w_gauge, GaugeView.bitmap((128 * dens).toInt(), s.cota, r?.first, r?.second, s.station ?: "Dunărea", dens))
                v.setImageViewBitmap(R.id.w_waves, wavesBitmap(dens))
            }
            v.setTextViewText(R.id.w_level,
                "24h ${Fmt.arrowCm(s.variatie)}${Fmt.signedInt(s.variatie)} cm · apă ${Fmt.d0(s.waterTemp)}°C")

            // Vreme acum
            v.setTextViewText(R.id.w_weather,
                "${Fmt.condEmoji(s.conditionNow)} ${Fmt.d1(s.airTemp)}°C   " +
                    "⏲ ${Fmt.pres(s.pressureNow)}${s.pressureTrendText?.let { " ($it)" } ?: ""}")
            v.setTextViewText(R.id.w_wind,
                "💨 ${Fmt.d0(s.windNow)} km/h din ${Fmt.dir(s.windDirNow)}" +
                    (s.gustNow?.let { ", rafale ${Fmt.d0(it)}" } ?: ""))

            // Apă murdară
            val tDot = when (s.turbidityLevel) { 2 -> "🔴"; 1 -> "🟡"; else -> "🟢" }
            v.setTextViewText(R.id.w_turb, "$tDot ${s.turbidityText}")

            // 5 zile (de mâine)
            val next = s.days.drop(1).take(5)
            DAY_IDS.forEachIndexed { i, (nameId, valId, fishId) ->
                val d = next.getOrNull(i)
                if (d == null) {
                    v.setTextViewText(nameId, ""); v.setTextViewText(valId, ""); v.setTextViewText(fishId, "")
                } else {
                    v.setTextViewText(nameId, "${Fmt.dayShort(d.date)} ${Fmt.condEmoji(d.condition)}")
                    v.setTextViewText(valId,
                        "${Fmt.d0(d.tMax)}°/${Fmt.d0(d.tMin)}°\n${Fmt.d0(d.windMax)} ${Fmt.dir(d.windDir)}\n" +
                            "${Fmt.d0(d.pressure)}\n🌊${d.levelCm ?: ""}${Fmt.arrow(d.levelTrend)}")
                    v.setTextViewText(fishId, Fishing.dot(d.fishScore))
                }
            }
            // Locațiile salvate (până la 3 în widget, toate în aplicație)
            val saved = Repo.loadSaved(ctx)
            val rowIds = listOf(R.id.w_s1, R.id.w_s2, R.id.w_s3)
            v.setViewVisibility(R.id.w_saved_title, if (saved.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE)
            rowIds.forEachIndexed { i, rid ->
                val sn = saved.getOrNull(i)
                if (sn == null) v.setViewVisibility(rid, android.view.View.GONE)
                else {
                    v.setViewVisibility(rid, android.view.View.VISIBLE)
                    v.setTextViewText(rid,
                        "${Fishing.dot(sn.fishScore)} ${sn.placeName}: ${Fishing.label(sn.fishScore)} · " +
                            "${Fmt.d0(sn.airTemp)}° · ${Fmt.d0(sn.windNow)} ${Fmt.dir(sn.windDirNow)} · " +
                            "${sn.cota?.let { "$it cm" } ?: "–"}")
                }
            }
            val cfg = RemoteConfig.get(ctx)
            v.setTextViewText(R.id.w_footer, "${cfg.releaseTitle} · ${cfg.releaseSubtitle}")
            mgr.updateAppWidget(id, v)
        }
    }
}
