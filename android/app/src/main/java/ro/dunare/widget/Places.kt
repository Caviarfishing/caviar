package ro.dunare.widget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class SavedPlace(val name: String, val lat: Double, val lon: Double)

/** Locațiile salvate de utilizator (afișate automat în aplicație și în widget). */
object Places {
    private const val PREFS = "places"
    const val MAX = 6

    /** Locuri de pescuit cunoscute din Deltă, pentru adăugare rapidă. */
    val PRESETS = listOf(
        SavedPlace("Tulcea", 45.18, 28.80),
        SavedPlace("Sulina", 45.155, 29.66),
        SavedPlace("Sfântu Gheorghe", 44.897, 29.593),
        SavedPlace("Crișan", 45.172, 29.381),
        SavedPlace("Mila 23", 45.226, 29.239),
        SavedPlace("Mahmudia", 45.084, 29.083),
        SavedPlace("Murighiol", 45.039, 29.163),
        SavedPlace("Uzlina", 45.068, 29.268),
        SavedPlace("Chilia Veche", 45.418, 29.288),
        SavedPlace("Caraorman", 45.064, 29.401),
        SavedPlace("Jurilovca", 44.766, 28.873),
        SavedPlace("Isaccea", 45.27, 28.46)
    )

    fun load(ctx: Context): List<SavedPlace> {
        val s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("list", null) ?: return emptyList()
        return runCatching {
            val a = JSONArray(s)
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                SavedPlace(o.getString("name"), o.getDouble("lat"), o.getDouble("lon"))
            }
        }.getOrDefault(emptyList())
    }

    private fun store(ctx: Context, list: List<SavedPlace>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("name", it.name).put("lat", it.lat).put("lon", it.lon)) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("list", a.toString()).apply()
    }

    /** Întoarce false dacă lista e plină sau locul există deja. */
    fun add(ctx: Context, p: SavedPlace): Boolean {
        val list = load(ctx)
        if (list.size >= MAX) return false
        if (list.any { DataSource.distKm(it.lat, it.lon, p.lat, p.lon) < 1.0 || it.name == p.name }) return false
        store(ctx, list + p); return true
    }

    fun remove(ctx: Context, name: String) {
        store(ctx, load(ctx).filterNot { it.name == name })
        if (activeName(ctx) == name) setActive(ctx, null)
    }

    // ---- Locația principală (afișată la deschidere și în widget). Standard: Tulcea ----

    /** La prima pornire Tulcea e salvată și devine locația standard. */
    fun ensureDefault(ctx: Context) {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (sp.getBoolean("init", false)) return
        if (load(ctx).isEmpty()) store(ctx, listOf(PRESETS[0]))
        sp.edit().putBoolean("init", true).putString("active", PRESETS[0].name).apply()
    }

    fun activeName(ctx: Context): String = active(ctx).name

    fun active(ctx: Context): SavedPlace {
        ensureDefault(ctx)
        val n = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("active", null)
        val list = load(ctx)
        return list.firstOrNull { it.name == n } ?: list.firstOrNull() ?: PRESETS[0]
    }

    fun setActive(ctx: Context, name: String?) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("active", name).apply()
    }
}
