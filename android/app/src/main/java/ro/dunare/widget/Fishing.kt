package ro.dunare.widget

import kotlin.math.abs

/**
 * Evaluarea condițiilor de pescuit la CRAP, pe baza regulilor folosite de crapari:
 * temperatura apei e factorul principal, apoi presiunea (stabilă sau în scădere lentă e bine,
 * schimbările bruște sunt rele), vântul (slab-moderat, cald din S/V e bine), nivelul apei
 * (stabil sau în creștere ușoară e bine, scăderea rapidă e rea) și calitatea apei.
 */
object Fishing {
    /** Praguri (se pot schimba online din RemoteConfig). */
    @Volatile var veryGood = 70
    @Volatile var good = 45

    data class Input(
        val waterTemp: Double?,
        val pressure: Double?,
        val pressureDelta24h: Double?,   // hPa față de acum 24h (sau ziua precedentă)
        val wind: Double?,               // km/h
        val gust: Double?,               // km/h
        val windDir: Int?,
        val condition: Int?,
        val levelChangeCm: Double?,      // cm/24h
        val turbidityLevel: Int
    )

    data class Result(val score: Int, val reasons: List<String>)

    fun evaluate(i: Input): Result {
        var s = 50
        val r = mutableListOf<String>()
        var cap = 100

        // 1. Temperatura apei (cel mai important)
        val wt = i.waterTemp
        when {
            wt == null -> r += "• Temperatura apei necunoscută"
            wt < 6 -> { s -= 35; cap = 30; r += "− Apa foarte rece (${Fmt.d0(wt)}°C): crapul stă aproape nemișcat" }
            wt < 10 -> { s -= 20; cap = 55; r += "− Apa rece (${Fmt.d0(wt)}°C): crapul mănâncă puțin, momeală mică" }
            wt < 14 -> { s -= 5; r += "• Apa răcoroasă (${Fmt.d0(wt)}°C): activitate moderată" }
            wt < 18 -> { s += 10; r += "+ Apa se încălzește (${Fmt.d0(wt)}°C): crapul devine activ" }
            wt <= 25 -> { s += 25; r += "+ Temperatură ideală a apei (${Fmt.d0(wt)}°C)" }
            wt <= 28 -> { s += 10; r += "+ Apă caldă (${Fmt.d0(wt)}°C): bine dimineața și seara" }
            else -> { s -= 5; r += "− Apă prea caldă (${Fmt.d0(wt)}°C): oxigen puțin, pește leneș" }
        }

        // 2. Presiunea atmosferică
        val dp = i.pressureDelta24h
        when {
            dp == null -> {}
            abs(dp) > 8 -> { s -= 20; r += "− Presiunea se schimbă brusc (${Fmt.signed(dp)} hPa/24h)" }
            dp > 3 -> { s -= 10; r += "− Presiune în creștere (${Fmt.signed(dp)} hPa): de obicei după front rece" }
            dp < -1 -> { s += 10; r += "+ Presiune în scădere lentă (${Fmt.signed(dp)} hPa): crapul se hrănește activ" }
            abs(dp) <= 2 -> { s += 5; r += "+ Presiune stabilă" }
        }
        i.pressure?.also { p ->
            if (p > 1030) { s -= 10; r += "− Presiune foarte mare (${Fmt.d0(p)} hPa)" }
            else if (p in 1005.0..1020.0) s += 5
        }

        // 3. Vântul
        val w = i.wind
        val g = i.gust ?: 0.0
        when {
            w == null -> {}
            w > 35 || g > 55 -> { s -= 25; cap = minOf(cap, 40); r += "− Vânt puternic (${Fmt.d0(w)} km/h, rafale ${Fmt.d0(g)}): nesigur pe apă" }
            w > 20 -> { s -= 5; r += "• Vânt moderat-tare (${Fmt.d0(w)} km/h)" }
            w >= 3 -> { s += 10; r += "+ Vânt slab-moderat (${Fmt.d0(w)} km/h): apa e oxigenată" }
        }
        i.windDir?.also { d ->
            if (d in 157..292) { s += 5; r += "+ Vânt cald din ${Fmt.dir(d)}" }
            else if (d >= 337 || d <= 90) { s -= 5; r += "− Vânt rece din ${Fmt.dir(d)}" }
        }

        // 4. Vremea
        when (i.condition) {
            8 -> { s -= 30; cap = minOf(cap, 20); r += "− Furtună/descărcări electrice: periculos" }
            6 -> { s -= 10; r += "− Ninsoare/lapoviță" }
            5 -> { s -= 5; r += "• Ploaie consistentă" }
            4, 2 -> { s += 5; r += "+ Cer înnorat/burniță: crapul e mai îndrăzneț" }
            0 -> r += "• Cer senin: caută apă mai adâncă ziua"
        }

        // 5. Nivelul Dunării
        i.levelChangeCm?.also { c ->
            when {
                c > 20 -> { s -= 10; r += "− Apa crește rapid (${Fmt.signed(c)} cm)" }
                c >= 3 -> { s += 5; r += "+ Apa crește ușor (${Fmt.signed(c)} cm): peștele vine spre mal" }
                c >= -3 -> { s += 5; r += "+ Nivel stabil" }
                c >= -10 -> { s -= 5; r += "− Apa scade (${Fmt.signed(c)} cm)" }
                else -> { s -= 15; r += "− Apa scade rapid (${Fmt.signed(c)} cm): peștele se retrage" }
            }
        }

        // 6. Calitatea apei
        when (i.turbidityLevel) {
            2 -> { s -= 20; r += "− Raportare AFDJ de apă murdară/poluare" }
            1 -> { s -= 5; r += "• Posibil apă tulbure" }
        }

        return Result(s.coerceIn(0, cap.coerceAtLeast(0)), r)
    }

    fun label(score: Int?): String = when {
        score == null -> "—"
        score >= veryGood -> "FOARTE BUNE"
        score >= good -> "BUNE"
        else -> "PROASTE"
    }

    fun color(score: Int?): Int = when {
        score == null -> 0xFF9E9E9E.toInt()
        score >= veryGood -> 0xFF4CAF50.toInt()
        score >= good -> 0xFFFFC107.toInt()
        else -> 0xFFF44336.toInt()
    }

    fun dot(score: Int?): String = when {
        score == null -> "⚪"
        score >= veryGood -> "🟢"
        score >= good -> "🟡"
        else -> "🔴"
    }
}
