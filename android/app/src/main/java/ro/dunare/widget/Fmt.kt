package ro.dunare.widget

import android.content.Context
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

object Fmt {
    // unitatea presiunii: hPa (implicit) sau mmHg, aleasa prin atingere pe pastila „Presiune” si salvata
    var mmHg = false
    fun loadUnits(ctx: Context) { mmHg = ctx.getSharedPreferences("units", Context.MODE_PRIVATE).getBoolean("mmhg", false) }
    fun togglePressure(ctx: Context) {
        mmHg = !mmHg
        ctx.getSharedPreferences("units", Context.MODE_PRIVATE).edit().putBoolean("mmhg", mmHg).apply()
    }
    fun pres(v: Double?): String = when {
        v == null -> "–"
        mmHg -> "${(v * 0.750062).roundToInt()} mmHg"
        else -> "${v.roundToInt()} hPa"
    }
    fun d0(v: Double?): String = v?.roundToInt()?.toString() ?: "–"
    fun d1(v: Double?): String = v?.let { String.format(Locale.US, "%.1f", it) } ?: "–"
    fun signed(v: Double): String = (if (v > 0) "+" else "") + d0(v)
    fun signedInt(v: Int?): String = v?.let { (if (it > 0) "+" else "") + it } ?: "–"
    fun dir(deg: Int?): String = deg?.let { Weather.degToCompass(it) } ?: "–"

    fun arrow(trend: Int?): String = when {
        trend == null -> "·"
        trend > 0 -> "▲"
        trend < 0 -> "▼"
        else -> "▬"
    }

    fun arrowCm(v: Int?): String = when {
        v == null -> ""
        v > 0 -> "▲"
        v < 0 -> "▼"
        else -> "▬"
    }

    fun condName(c: Int?): String = when (c) {
        0 -> "Senin"; 1 -> "Parțial noros"; 2 -> "Noros"; 3 -> "Ceață"; 4 -> "Burniță"
        5 -> "Ploaie"; 6 -> "Ninsoare/lapoviță"; 7 -> "Averse"; 8 -> "Furtună"
        else -> "–"
    }

    fun condEmoji(c: Int?): String = when (c) {
        0 -> "☀️"; 1 -> "⛅"; 2 -> "☁️"; 3 -> "🌫️"; 4 -> "🌦️"
        5 -> "🌧️"; 6 -> "🌨️"; 7 -> "🌦️"; 8 -> "⛈️"
        else -> "·"
    }

    fun dayShort(date: String): String {
        val d = runCatching { LocalDate.parse(date) }.getOrNull() ?: return date
        if (d == LocalDate.now(Weather.ZONE)) return "Azi"
        return when (d.dayOfWeek) {
            DayOfWeek.MONDAY -> "Lu"; DayOfWeek.TUESDAY -> "Ma"; DayOfWeek.WEDNESDAY -> "Mi"
            DayOfWeek.THURSDAY -> "Jo"; DayOfWeek.FRIDAY -> "Vi"; DayOfWeek.SATURDAY -> "Sâ"
            else -> "Du"
        }
    }

    fun time(ms: Long?): String =
        ms?.let { SimpleDateFormat("HH:mm", Locale("ro")).format(Date(it)) } ?: "–"

    fun dateTime(ms: Long?): String =
        ms?.let { SimpleDateFormat("dd.MM HH:mm", Locale("ro")).format(Date(it)) } ?: "–"
}
