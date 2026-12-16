package ro.caviar.afumatoare

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** O etapă a programului: releul ține temperatura camerei între [min] și [max] timp de [minutes]. */
data class Stage(
    var name: String,
    var min: Double,
    var max: Double,
    var minutes: Int
) {
    fun toJson(): JSONObject = JSONObject()
        .put("name", name).put("min", min).put("max", max).put("minutes", minutes)

    companion object {
        fun fromJson(o: JSONObject) = Stage(
            o.getString("name"), o.getDouble("min"), o.getDouble("max"), o.getInt("minutes")
        )
    }
}

/** Un mod de afumare (ex. cârnați), cu etapele lui și temperatura țintă din miez (doar informativ). */
data class Mode(
    val id: String,
    var name: String,
    var coreTemp: Int,
    val stages: MutableList<Stage>
) {
    val totalMinutes: Int get() = stages.sumOf { it.minutes }

    fun summary(): String = stages.joinToString(" → ") {
        "${it.name} ${fmt(it.min)}–${fmt(it.max)}°C ${durationText(it.minutes)}"
    } + (if (coreTemp > 0) "\nMiez: ${coreTemp}°C · " else "\n") + "total ${durationText(totalMinutes)}"

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("coreTemp", coreTemp)
        .put("stages", JSONArray().apply { stages.forEach { put(it.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject): Mode {
            val arr = o.getJSONArray("stages")
            val list = MutableList(arr.length()) { Stage.fromJson(arr.getJSONObject(it)) }
            return Mode(o.getString("id"), o.getString("name"), o.optInt("coreTemp", 70), list)
        }
    }
}

fun fmt(d: Double): String = if (d == Math.floor(d)) d.toInt().toString() else String.format("%.1f", d)

fun durationText(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> "${m} min"
        m == 0 -> "${h} h"
        else -> "${h} h ${m} min"
    }
}

object Modes {
    /** Programele implicite. Se pot modifica din aplicație (apăsare lungă pe mod). */
    fun defaults(): List<Mode> = listOf(
        Mode("carnati", "Cârnați porc", 72, mutableListOf(
            Stage("Uscare", 50.0, 55.0, 60),
            Stage("Afumare", 60.0, 65.0, 240),
            Stage("Finalizare", 80.0, 85.0, 180)
        )),
        Mode("sunca", "Șuncă / pulpă", 69, mutableListOf(
            Stage("Uscare", 50.0, 55.0, 60),
            Stage("Afumare", 60.0, 70.0, 240),
            Stage("Finalizare", 75.0, 80.0, 180)
        )),
        Mode("costita", "Costiță / pastramă", 70, mutableListOf(
            Stage("Uscare", 50.0, 55.0, 60),
            Stage("Afumare", 60.0, 70.0, 240),
            Stage("Finalizare", 75.0, 80.0, 120)
        )),
        Mode("peste", "Pește", 63, mutableListOf(
            Stage("Uscare", 30.0, 40.0, 60),
            Stage("Afumare", 50.0, 60.0, 60),
            Stage("Finalizare", 70.0, 80.0, 60)
        ))
    )

    fun load(ctx: Context): MutableList<Mode> {
        val raw = Prefs.p(ctx).getString("modes", null) ?: return defaults().toMutableList()
        return try {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { Mode.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            defaults().toMutableList()
        }
    }

    fun save(ctx: Context, modes: List<Mode>) {
        val arr = JSONArray().apply { modes.forEach { put(it.toJson()) } }
        Prefs.p(ctx).edit().putString("modes", arr.toString()).apply()
    }

    fun find(ctx: Context, id: String): Mode? = load(ctx).firstOrNull { it.id == id }

    const val VAR_COOKED = "gatit"     // afumat și gătit: toate etapele
    const val VAR_SMOKED = "afumat"    // doar afumat: fără etapa de finalizare (gătire)
    const val VAR_COLD = "rece"        // crud-uscat: afumare la rece, temperatură joasă

    /** Construiește programul efectiv după varianta aleasă la pornire. */
    fun variant(m: Mode, kind: String, coldHours: Int = 8): Mode = when (kind) {
        VAR_SMOKED -> Mode(m.id, "${m.name} – doar afumat", m.coreTemp,
            m.stages.dropLast(1).map { it.copy() }.toMutableList().ifEmpty { m.stages.map { it.copy() }.toMutableList() })
        VAR_COLD -> Mode(m.id, "${m.name} – crud-uscat (la rece)", 0,
            mutableListOf(Stage("Afumare la rece", 18.0, 25.0, coldHours * 60)))
        else -> Mode(m.id, "${m.name} – afumat și gătit", m.coreTemp, m.stages.map { it.copy() }.toMutableList())
    }

    /** Programul aflat în curs (salvat la pornire, ca modificările ulterioare să nu-l strice). */
    fun running(ctx: Context): Mode? {
        val raw = Prefs.p(ctx).getString(Prefs.RUN_PROGRAM, null) ?: return null
        return try { Mode.fromJson(JSONObject(raw)) } catch (e: Exception) { null }
    }
}
