package ro.caviar.afumatoare

import android.content.Context
import android.content.SharedPreferences

/** Toate setările și starea programului, salvate pe telefon. */
object Prefs {
    fun p(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("afumatoare", Context.MODE_PRIVATE)

    // --- cont eWeLink (Developer Center) ---
    fun appId(ctx: Context) = p(ctx).getString("appId", "")!!.trim()
    fun appSecret(ctx: Context) = p(ctx).getString("appSecret", "")!!.trim()
    fun redirectUrl(ctx: Context) = p(ctx).getString("redirectUrl", DEFAULT_REDIRECT)!!.trim()
    fun region(ctx: Context) = p(ctx).getString("region", "eu")!!
    fun accessToken(ctx: Context) = p(ctx).getString("at", "")!!
    fun refreshToken(ctx: Context) = p(ctx).getString("rt", "")!!
    fun atExpires(ctx: Context) = p(ctx).getLong("atExp", 0L)

    fun isLoggedIn(ctx: Context) = accessToken(ctx).isNotEmpty()

    fun saveTokens(ctx: Context, at: String, rt: String, atExp: Long) {
        p(ctx).edit().putString("at", at).putString("rt", rt).putLong("atExp", atExp).apply()
    }

    fun logout(ctx: Context) {
        p(ctx).edit().remove("at").remove("rt").remove("atExp").apply()
    }

    // --- dispozitiv ---
    fun deviceId(ctx: Context) = p(ctx).getString("deviceId", "")!!
    fun deviceName(ctx: Context) = p(ctx).getString("deviceName", "")!!

    // --- starea programului (scrisă de serviciu, citită de ecran) ---
    const val RUNNING = "running"
    const val MODE_ID = "run_mode"
    const val RUN_PROGRAM = "run_program"   // JSON cu programul efectiv
    const val STAGE = "run_stage"
    const val STAGE_START = "run_stage_start"
    const val PROGRAM_START = "run_start"
    const val LAST_TEMP = "last_temp"          // String: "58.4" sau "" dacă necunoscut
    const val LAST_SWITCH = "last_switch"      // "on" / "off" / ""
    const val LAST_UPDATE = "last_update"      // ms
    const val LAST_MESSAGE = "last_msg"        // text de stare / eroare
    const val FINISHED_MSG = "finished_msg"

    const val DEFAULT_REDIRECT = "https://caviarfishing.github.io/afumatoare/callback"
}
