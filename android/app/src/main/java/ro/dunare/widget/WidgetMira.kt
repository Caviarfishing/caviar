package ro.dunare.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.sin

/**
 * Mira hidrometrică pentru widget (imagine fixă): rigla alb-roșu-negru cu diviziuni la 10 cm,
 * apa cu valuri până la cotă, creasta aurie și săgeata aurie la nivelul apei.
 */
object WidgetMira {
    private val RED = Color.rgb(196, 32, 38)
    private val BLK = Color.rgb(22, 22, 24)

    fun make(wPx: Int, hPx: Int, cota: Int?, dens: Float): Bitmap {
        val w = wPx.coerceAtLeast(40).toFloat()
        val h = hPx.coerceAtLeast(40).toFloat()
        val b = Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val cv = cota ?: 0
        val wl = h * 0.56f                       // nivelul apei pe imagine
        val px = h / 130f                        // px pe cm: se vede cam ±60 cm în jurul cotei
        fun y(cm: Float) = wl - (cm - cv) * px

        // rigla
        val sw = (w * 0.50f).coerceAtMost(h * 0.42f)
        val sx = w * 0.34f
        val r = sw * 0.10f
        c.save()
        c.clipPath(Path().apply { addRoundRect(RectF(sx, h * 0.02f, sx + sw, h * 0.98f), r, r, Path.Direction.CW) })
        p.shader = LinearGradient(sx, 0f, sx + sw, 0f,
            intArrayOf(Color.rgb(196, 193, 186), Color.rgb(246, 243, 234), Color.rgb(200, 197, 190)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(sx, 0f, sx + sw, h, p); p.shader = null
        val cLo = ((cv - (h - wl) / px) / 10).toInt() * 10 - 20
        val cHi = ((cv + wl / px) / 10).toInt() * 10 + 20
        val ew = sw / 2 - sw * 0.10f
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            textSize = (px * 6.2f).coerceIn(7 * dens, 16 * dens)
        }
        var cm = cLo
        while (cm <= cHi) {
            val col = if (Math.floorMod(cm / 100, 2) == 1 && cm >= 0) RED else BLK
            p.color = col
            val side = Math.floorMod(cm / 10, 2)
            val x0 = if (side == 0) sx + sw * 0.07f else sx + sw / 2 + sw * 0.03f
            if (side == 0) c.drawRect(x0, y(cm + 5f), x0 + ew * 0.28f, y(cm.toFloat()), p)
            else c.drawRect(x0 + ew * 0.72f, y(cm + 5f), x0 + ew, y(cm.toFloat()), p)
            for (j in intArrayOf(0, 2, 4)) c.drawRect(x0, y(cm + j + 1f), x0 + ew, y(cm + j.toFloat()), p)
            txt.color = col
            val label = if (cm >= 0) "${cm / 10}" else "-${-cm / 10}"
            val fx = if (side == 0) sx + sw / 2 + sw * 0.06f else sx + sw * 0.08f
            c.drawText(label, fx, y(cm + 2.5f), txt)
            cm += 10
        }
        c.restore()

        // apa: patru straturi translucide cu valuri, creasta aurie
        val cols = intArrayOf(Color.argb(120, 30, 84, 132), Color.argb(135, 20, 60, 100), Color.argb(160, 10, 34, 60), Color.argb(185, 6, 20, 38))
        fun surf(x: Float, k: Int) = wl + k * h * 0.07f + h * 0.012f * sin(x / w * 2.6f * PI.toFloat() + k * 1.3f)
        val path = Path()
        for (k in 0 until 4) {
            path.reset(); path.moveTo(0f, h)
            var x = 0f
            while (x <= w + 2) { path.lineTo(x, surf(x, k)); x += 2f * dens }
            path.lineTo(w, h); path.close()
            p.color = cols[k]; c.drawPath(path, p)
        }
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * dens; p.color = Theme.GOLD_LIGHT
        path.reset(); var x = 0f
        while (x <= w + 2) { if (x == 0f) path.moveTo(x, surf(x, 0)) else path.lineTo(x, surf(x, 0)); x += 2f * dens }
        c.drawPath(path, p); p.style = Paint.Style.FILL

        // săgeata aurie la nivelul apei
        val a = (h * 0.05f).coerceIn(4 * dens, 9 * dens)
        p.color = Theme.GOLD
        path.reset(); path.moveTo(sx - a * 0.4f, wl); path.lineTo(sx - a * 1.9f, wl - a); path.lineTo(sx - a * 1.9f, wl + a); path.close()
        c.drawPath(path, p)
        return b
    }
}
