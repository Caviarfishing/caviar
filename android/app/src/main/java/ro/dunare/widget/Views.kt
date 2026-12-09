package ro.dunare.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Tema comună cu ceasul Garmin: bleumarin închis spre negru, auriu, valuri animate. */
object Theme {
    val BG_TOP = Color.parseColor("#0B1A2B")
    val BG_BOT = Color.parseColor("#03070C")
    val NAVY = Color.parseColor("#0F2236")
    val GOLD = Color.parseColor("#C9A04B")
    val GOLD_LIGHT = Color.parseColor("#F1D58C")
    val GOLD_DARK = Color.parseColor("#8E6A25")
    val BLUE = Color.parseColor("#5FB4FF")
    val ORANGE = Color.parseColor("#FF9A3D")
    val GREEN = Color.parseColor("#66BB6A")
    val RED = Color.parseColor("#EF5350")
    val MUTED = Color.parseColor("#9FB0C2")
    val CARD = Color.parseColor("#1AFFFFFF")
    val TRACK = Color.parseColor("#22FFFFFF")
    val LIGHT: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    val THIN: Typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
    val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val REGULAR: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    fun withAlpha(c: Int, a: Int) = Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))
}

private fun paint(c: Int = Color.WHITE, style: Paint.Style = Paint.Style.FILL) =
    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c; this.style = style }

// ============================================================================================
// Fundal animat: degradeu bleumarin → negru, cu valuri care se mișcă independent jos
// ============================================================================================
class WaveBackground(ctx: Context) : View(ctx) {
    private val p = paint()
    private val path = Path()
    private var phase = 0f
    private var bg: LinearGradient? = null

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        bg = LinearGradient(0f, 0f, 0f, h.toFloat(), Theme.BG_TOP, Theme.BG_BOT, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.shader = bg; c.drawRect(0f, 0f, w, h, p); p.shader = null
        drawWaves(c, 0f, h * 0.80f, w, h, phase, 1f)
        phase += 0.035f
        if (isShown) postInvalidateOnAnimation()
    }

    companion object {
        private val LV = floatArrayOf(0.00f, 0.30f, 0.55f, 0.78f)
        private val SP = floatArrayOf(0.9f, -1.3f, 1.7f, -0.8f)
        private val WL = floatArrayOf(1.2f, 0.95f, 1.45f, 1.05f)
        private val AMP = floatArrayOf(0.060f, 0.050f, 0.045f, 0.035f)
        private val COL = intArrayOf(
            Color.argb(70, 30, 70, 110), Color.argb(90, 22, 56, 92),
            Color.argb(120, 14, 40, 70), Color.argb(170, 8, 24, 44)
        )

        /** Patru straturi de valuri între top și bottom; viteze și lungimi de undă diferite. */
        fun drawWaves(c: Canvas, x0: Float, top: Float, w: Float, bottom: Float, phase: Float, alpha: Float) {
            val p = paint(); val path = Path()
            val band = bottom - top
            for (k in 0 until 4) {
                val y0 = top + band * LV[k]
                val amp = max(3f, w * AMP[k] * 0.35f)
                val lam = w * WL[k] / 2.2f
                path.reset(); path.moveTo(x0, bottom)
                var x = 0f
                while (x <= w + 6f) {
                    val y = y0 + sin((x / lam) * 2f * PI.toFloat() + phase * SP[k]) * amp +
                        sin((x / (lam * 0.47f)) + phase * SP[k] * 1.6f) * amp * 0.35f
                    path.lineTo(x0 + x, y); x += 6f
                }
                path.lineTo(x0 + w, bottom); path.close()
                p.color = COL[k]; p.alpha = (Color.alpha(COL[k]) * alpha).toInt()
                c.drawPath(path, p)
                // creasta aurie fină pe primul strat
                if (k == 0) {
                    val cp = paint(Theme.withAlpha(Theme.GOLD, (60 * alpha).toInt()), Paint.Style.STROKE).apply { strokeWidth = 2f }
                    val crest = Path(); x = 0f
                    while (x <= w + 6f) {
                        val y = y0 + sin((x / lam) * 2f * PI.toFloat() + phase * SP[k]) * amp +
                            sin((x / (lam * 0.47f)) + phase * SP[k] * 1.6f) * amp * 0.35f
                        if (x == 0f) crest.moveTo(x0 + x, y) else crest.lineTo(x0 + x, y); x += 6f
                    }
                    c.drawPath(crest, cp)
                }
            }
        }
    }
}

// ============================================================================================
// Inelul auriu: nivelul față de minimul / maximul istoric al stației
// ============================================================================================
class GaugeView(ctx: Context) : View(ctx) {
    var value: Int? = null
    var minV: Int? = null
    var maxV: Int? = null
    var title: String = ""
    private var anim = 0f

    fun set(v: Int?, mn: Int?, mx: Int?, t: String) {
        val changed = v != value
        value = v; minV = mn; maxV = mx; title = t
        if (changed || anim == 0f) {
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1100; interpolator = DecelerateInterpolator(2f)
                addUpdateListener { anim = it.animatedValue as Float; invalidate() }
            }.start()
        } else invalidate()
    }

    override fun onMeasure(wm: Int, hm: Int) {
        val w = MeasureSpec.getSize(wm)
        setMeasuredDimension(w, (w * 0.86f).toInt())
    }

    override fun onDraw(c: Canvas) {
        draw(c, width.toFloat(), height.toFloat(), value, minV, maxV, title, anim, resources.displayMetrics.density)
    }

    companion object {
        fun frac(v: Int?, mn: Int?, mx: Int?): Float {
            if (v == null) return 0f
            val lo = min(mn ?: (v - 100), v); val hi = max(mx ?: (v + 100), v)
            return if (hi <= lo) 0.5f else ((v - lo).toFloat() / (hi - lo)).coerceIn(0.02f, 1f)
        }

        /** Desenul e folosit și de widgetul de pe ecranul principal (pe bitmap). */
        fun draw(c: Canvas, w: Float, h: Float, v: Int?, mn: Int?, mx: Int?, title: String, anim: Float, dens: Float) {
            val cx = w / 2f
            val r = min(w, h * 1.16f) * 0.40f
            val cy = r + 14f * dens
            val sw = r * 0.085f
            val oval = RectF(cx - r, cy - r, cx + r, cy + r)
            val track = paint(Theme.TRACK, Paint.Style.STROKE).apply { strokeWidth = sw; strokeCap = Paint.Cap.ROUND }
            c.drawArc(oval, 135f, 270f, false, track)
            // gradații fine
            val tick = paint(Theme.withAlpha(Color.WHITE, 50), Paint.Style.STROKE).apply { strokeWidth = 1.2f * dens }
            for (i in 0..27) {
                val a = Math.toRadians((135 + i * 10).toDouble())
                val r1 = r - sw * 1.25f; val r2 = r - sw * (if (i % 3 == 0) 2.1f else 1.7f)
                c.drawLine(cx + (cos(a) * r1).toFloat(), cy + (sin(a) * r1).toFloat(),
                    cx + (cos(a) * r2).toFloat(), cy + (sin(a) * r2).toFloat(), tick)
            }
            val f = frac(v, mn, mx) * anim
            if (v != null) {
                val gp = paint(Theme.GOLD, Paint.Style.STROKE).apply {
                    strokeWidth = sw; strokeCap = Paint.Cap.ROUND
                    shader = LinearGradient(cx - r, cy + r, cx + r, cy - r,
                        intArrayOf(Theme.GOLD_DARK, Theme.GOLD, Theme.GOLD_LIGHT), null, Shader.TileMode.CLAMP)
                }
                // strălucire
                val glow = paint(Theme.withAlpha(Theme.GOLD, 45), Paint.Style.STROKE).apply {
                    strokeWidth = sw * 2.4f; strokeCap = Paint.Cap.ROUND
                }
                c.drawArc(oval, 135f, 270f * f, false, glow)
                c.drawArc(oval, 135f, 270f * f, false, gp)
                val a = Math.toRadians((135 + 270 * f).toDouble())
                val kx = cx + (cos(a) * r).toFloat(); val ky = cy + (sin(a) * r).toFloat()
                c.drawCircle(kx, ky, sw * 0.95f, paint(Color.WHITE))
                c.drawCircle(kx, ky, sw * 0.55f, paint(Theme.GOLD))
            }
            val t = paint(Color.WHITE).apply { textAlign = Paint.Align.CENTER }
            t.typeface = Theme.MEDIUM; t.textSize = r * 0.15f; t.color = Theme.GOLD
            c.drawText(title.uppercase(), cx, cy - r * 0.38f, t)
            t.typeface = Theme.THIN; t.textSize = r * 0.62f; t.color = Color.WHITE
            val shown = if (v == null) "–" else ((v * min(1f, anim * 1.15f)).toInt()).toString()
            c.drawText(shown, cx, cy + r * 0.20f, t)
            t.typeface = Theme.LIGHT; t.textSize = r * 0.15f; t.color = Theme.MUTED
            c.drawText("cm", cx, cy + r * 0.44f, t)
            if (mn != null && mx != null) {
                t.textSize = r * 0.115f
                val by = cy + r * 0.92f
                c.drawText("min $mn", cx - r * 0.62f, by, t)
                c.drawText("max $mx", cx + r * 0.62f, by, t)
            }
        }

        fun bitmap(sizePx: Int, v: Int?, mn: Int?, mx: Int?, title: String, dens: Float): Bitmap {
            val b = Bitmap.createBitmap(sizePx, (sizePx * 0.86f).toInt(), Bitmap.Config.ARGB_8888)
            draw(Canvas(b), b.width.toFloat(), b.height.toFloat(), v, mn, mx, title, 1f, dens)
            return b
        }
    }
}

// ============================================================================================
// Grafic pe 5 zile cu valoarea scrisă deasupra fiecărui punct
// ============================================================================================
class LineChartView(ctx: Context) : View(ctx) {
    data class Series(val values: List<Double?>, val color: Int, val suffix: String, val colorByToday: Boolean = false)

    var labels: List<String> = emptyList()
    var series: List<Series> = emptyList()
    private val d = resources.displayMetrics.density

    override fun onMeasure(wm: Int, hm: Int) = setMeasuredDimension(MeasureSpec.getSize(wm), ((if (series.size > 1) 156 else 128) * d).toInt())

    override fun onDraw(c: Canvas) {
        val n = labels.size
        if (n == 0 || series.isEmpty()) return
        val w = width.toFloat(); val h = height.toFloat()
        val padX = 22 * d; val top = 30 * d; val bot = h - (if (series.size > 1) 52 else 26) * d
        val all = series.flatMap { it.values }.filterNotNull()
        if (all.isEmpty()) return
        var lo = all.min(); var hi = all.max()
        if (hi - lo < 1e-6) { lo -= 1; hi += 1 }
        fun x(i: Int) = if (n == 1) w / 2 else padX + (w - 2 * padX) * i / (n - 1)
        fun y(v: Double) = (bot - (bot - top) * ((v - lo) / (hi - lo))).toFloat()
        // ghidaje
        val g = paint(Theme.withAlpha(Color.WHITE, 22), Paint.Style.STROKE).apply { strokeWidth = 1f }
        for (k in 0..2) { val yy = top + (bot - top) * k / 2f; c.drawLine(padX * 0.4f, yy, w - padX * 0.4f, yy, g) }
        val txt = paint().apply { textAlign = Paint.Align.CENTER; typeface = Theme.REGULAR; textSize = 12.5f * d }
        for ((si, s) in series.withIndex()) {
            val pts = s.values.mapIndexedNotNull { i, v -> v?.let { i to it } }
            if (pts.isEmpty()) continue
            // umplere sub prima serie
            if (si == 0 && pts.size > 1) {
                val fill = Path().apply {
                    moveTo(x(pts.first().first), bot)
                    pts.forEach { (i, v) -> lineTo(x(i), y(v)) }
                    lineTo(x(pts.last().first), bot); close()
                }
                c.drawPath(fill, paint().apply {
                    shader = LinearGradient(0f, top, 0f, bot, Theme.withAlpha(s.color, 70), Theme.withAlpha(s.color, 0), Shader.TileMode.CLAMP)
                })
            }
            val line = Path()
            pts.forEachIndexed { k, (i, v) ->
                if (k == 0) line.moveTo(x(i), y(v)) else {
                    val (pi, pv) = pts[k - 1]
                    val mx = (x(pi) + x(i)) / 2
                    line.cubicTo(mx, y(pv), mx, y(v), x(i), y(v))
                }
            }
            c.drawPath(line, paint(s.color, Paint.Style.STROKE).apply { strokeWidth = 2.6f * d; strokeCap = Paint.Cap.ROUND })
            val today = s.values.firstOrNull()
            pts.forEach { (i, v) ->
                c.drawCircle(x(i), y(v), 4.6f * d, paint(Theme.BG_BOT))
                c.drawCircle(x(i), y(v), 3.4f * d, paint(s.color))
                txt.color = when {
                    !s.colorByToday -> if (series.size > 1) s.color else Color.WHITE
                    i == 0 || today == null -> Color.WHITE
                    v > today -> Theme.BLUE
                    v < today -> Theme.ORANGE
                    else -> Color.WHITE
                }
                val above = si == 0
                val ty = if (above) y(v) - 9 * d else y(v) + 18 * d
                c.drawText("${Math.round(v)}${s.suffix}", x(i), ty, txt)
            }
        }
        txt.color = Theme.MUTED; txt.textSize = 12f * d
        labels.forEachIndexed { i, l ->
            txt.color = if (i == 0) Color.WHITE else Theme.MUTED
            c.drawText(l, x(i), h - 6 * d, txt)
        }
    }
}

// ============================================================================================
// Scenă meteo animată (ca pe ceas): soare, nori, ploaie, furtună, ninsoare, ceață, noapte
// ============================================================================================
class WeatherSceneView(ctx: Context) : View(ctx) {
    /** 0 senin, 1 parțial noros, 2 noros, 3 ploaie, 4 furtună, 5 ninsoare, 6 ceață */
    var kind = 0
    var night = false
    var temp: String = "–"
    var line1: String = ""
    var line2: String = ""
    private var t = 0f
    private val d = resources.displayMetrics.density
    private val clip = Path()

    companion object {
        fun kindOf(cond: Int?): Int = when (cond) {
            0 -> 0; 1 -> 1; 2 -> 2; 3 -> 6; 4, 5, 7 -> 3; 6 -> 5; 8 -> 4; else -> 2
        }

        /** Răsărit/apus aproximativ pentru Delta Dunării (lat ~45°), după ziua din an. */
        fun isNight(now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(Weather.ZONE)): Boolean {
            val doy = now.dayOfYear
            val dl = 12.0 + 3.4 * sin(2 * PI * (doy - 80) / 365.0)     // ore de lumină
            val noon = 12.9 + if (now.zone.rules.isDaylightSavings(now.toInstant())) 1.0 else 0.0
            val hr = now.hour + now.minute / 60.0
            return hr < noon - dl / 2 || hr > noon + dl / 2
        }

        private fun rnd(i: Int, k: Int): Float {
            val x = sin((i * 12.9898 + k * 78.233)) * 43758.5453
            return (x - Math.floor(x)).toFloat()
        }
    }

    override fun onMeasure(wm: Int, hm: Int) = setMeasuredDimension(MeasureSpec.getSize(wm), (250 * d).toInt())

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        clip.reset(); clip.addRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), 26 * d, 26 * d, Path.Direction.CW)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.save(); c.clipPath(clip)
        sky(c, w, h)
        val sx = w * 0.72f; val sy = h * 0.34f; val sr = h * 0.14f
        when (kind) {
            0 -> if (night) moon(c, sx, sy, sr) else sun(c, sx, sy, sr, true)
            1 -> { if (night) moon(c, sx, sy, sr) else sun(c, sx, sy, sr, false); cloud(c, sx - sr * 0.4f + drift(0.6f, w * 0.06f), sy + sr * 0.7f, sr * 1.15f, 235) }
            2 -> { cloud(c, w * 0.62f + drift(0.4f, w * 0.05f), h * 0.30f, h * 0.17f, 170); cloud(c, w * 0.80f + drift(-0.5f, w * 0.05f), h * 0.42f, h * 0.15f, 215) }
            3 -> { cloud(c, w * 0.70f + drift(0.3f, w * 0.03f), h * 0.28f, h * 0.18f, 150); rain(c, w, h, false) }
            4 -> storm(c, w, h)
            5 -> { cloud(c, w * 0.70f + drift(0.3f, w * 0.03f), h * 0.28f, h * 0.17f, 190); snow(c, w, h) }
            6 -> fog(c, w, h)
        }
        if (night && (kind == 0 || kind == 1)) stars(c, w, h)
        WaveBackground.drawWaves(c, 0f, h * 0.80f, w, h, t * 3f, 1f)
        if (kind == 0 && !night) glints(c, sx, w, h)
        // texte
        val tp = paint().apply { typeface = Theme.THIN; textSize = 78 * d; color = Color.WHITE }
        c.drawText(temp, 20 * d, h * 0.45f, tp)
        tp.typeface = Theme.REGULAR; tp.textSize = 17 * d
        c.drawText(line1, 22 * d, h * 0.45f + 28 * d, tp)
        tp.typeface = Theme.LIGHT; tp.textSize = 14 * d; tp.color = Theme.MUTED
        c.drawText(line2, 22 * d, h * 0.45f + 50 * d, tp)
        c.restore()
        c.drawPath(clip, paint(Theme.withAlpha(Theme.GOLD, 150), Paint.Style.STROKE).apply { strokeWidth = 1.4f * d })
        t += 0.016f
        if (isShown) postInvalidateOnAnimation()
    }

    private fun drift(speed: Float, amp: Float) = sin(t * speed) * amp

    private fun sky(c: Canvas, w: Float, h: Float) {
        val (a, b) = when {
            night -> Color.parseColor("#050B18") to Color.parseColor("#0E1F38")
            kind == 0 -> Color.parseColor("#1B4F86") to Color.parseColor("#3C7DB8")
            kind == 1 -> Color.parseColor("#1D466F") to Color.parseColor("#3A6C99")
            kind == 4 -> Color.parseColor("#0C1119") to Color.parseColor("#232C38")
            kind == 6 -> Color.parseColor("#3A4654") to Color.parseColor("#5F6C79")
            else -> Color.parseColor("#1C2A3A") to Color.parseColor("#3B4C5E")
        }
        c.drawRect(0f, 0f, w, h, paint().apply { shader = LinearGradient(0f, 0f, 0f, h, a, b, Shader.TileMode.CLAMP) })
    }

    private fun sun(c: Canvas, x: Float, y: Float, r: Float, rays: Boolean) {
        val pulse = 1f + sin(t * 1.4f) * 0.04f
        c.drawCircle(x, y, r * 3.2f * pulse, paint().apply {
            shader = RadialGradient(x, y, r * 3.2f * pulse, intArrayOf(Color.argb(110, 255, 214, 120), Color.argb(0, 255, 190, 90)), null, Shader.TileMode.CLAMP)
        })
        if (rays) {
            val rp = paint(Color.argb(60, 255, 230, 160), Paint.Style.STROKE).apply { strokeWidth = r * 0.10f; strokeCap = Paint.Cap.ROUND }
            for (i in 0 until 12) {
                val a = t * 0.25f + i * (PI.toFloat() / 6)
                val r1 = r * 1.35f; val r2 = r * (1.75f + 0.12f * sin(t * 2f + i))
                c.drawLine(x + cos(a) * r1, y + sin(a) * r1, x + cos(a) * r2, y + sin(a) * r2, rp)
            }
        }
        c.drawCircle(x, y, r, paint().apply {
            shader = RadialGradient(x - r * 0.3f, y - r * 0.3f, r * 1.3f, intArrayOf(Color.parseColor("#FFF6D0"), Color.parseColor("#FFD46A"), Color.parseColor("#F5A623")), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        })
    }

    private fun moon(c: Canvas, x: Float, y: Float, r: Float) {
        c.drawCircle(x, y, r * 2.4f, paint().apply {
            shader = RadialGradient(x, y, r * 2.4f, intArrayOf(Color.argb(70, 200, 215, 255), Color.argb(0, 200, 215, 255)), null, Shader.TileMode.CLAMP)
        })
        // secera: discul lunii minus un disc decalat (fără pată întunecată peste cer)
        val full = Path().apply { addCircle(x, y, r * 0.85f, Path.Direction.CW) }
        val cut = Path().apply { addCircle(x + r * 0.38f, y - r * 0.22f, r * 0.78f, Path.Direction.CW) }
        full.op(cut, Path.Op.DIFFERENCE)
        c.drawPath(full, paint(Color.parseColor("#E9EEF7")))
    }

    private fun stars(c: Canvas, w: Float, h: Float) {
        val p = paint()
        for (i in 0 until 40) {
            val x = rnd(i, 1) * w; val y = rnd(i, 2) * h * 0.62f
            val tw = 0.5f + 0.5f * sin(t * (1.5f + rnd(i, 3) * 3f) + i)
            p.color = Color.argb((60 + 180 * tw).toInt(), 255, 255, 255)
            c.drawCircle(x, y, (0.7f + rnd(i, 4) * 1.3f) * d, p)
        }
    }

    private fun cloud(c: Canvas, x: Float, y: Float, s: Float, alpha: Int) {
        val shade = paint().apply {
            shader = LinearGradient(0f, y - s, 0f, y + s * 0.6f,
                Color.argb(alpha, 250, 252, 255), Color.argb(alpha, 150, 165, 185), Shader.TileMode.CLAMP)
        }
        c.drawCircle(x - s * 0.75f, y + s * 0.10f, s * 0.48f, shade)
        c.drawCircle(x - s * 0.20f, y - s * 0.25f, s * 0.68f, shade)
        c.drawCircle(x + s * 0.45f, y - s * 0.05f, s * 0.55f, shade)
        c.drawCircle(x + s * 0.95f, y + s * 0.18f, s * 0.40f, shade)
        c.drawRoundRect(RectF(x - s * 1.2f, y, x + s * 1.35f, y + s * 0.58f), s * 0.3f, s * 0.3f, shade)
    }

    private fun rain(c: Canvas, w: Float, h: Float, heavy: Boolean) {
        val p = paint(Color.argb(150, 190, 215, 245), Paint.Style.STROKE).apply { strokeWidth = 1.5f * d; strokeCap = Paint.Cap.ROUND }
        val n = if (heavy) 90 else 60
        for (i in 0 until n) {
            val sp = 0.9f + rnd(i, 1) * 0.6f
            val yy = ((rnd(i, 2) + t * sp * 1.6f) % 1f) * (h * 1.1f) - h * 0.05f
            val xx = ((rnd(i, 3) * w * 1.2f) - yy * 0.25f)
            val len = (12 + rnd(i, 4) * 10) * d
            c.drawLine(xx, yy, xx - len * 0.25f, yy + len, p)
        }
    }

    private fun storm(c: Canvas, w: Float, h: Float) {
        val cyc = (t * 0.6f) % 1f
        if (cyc < 0.05f || (cyc > 0.08f && cyc < 0.11f))
            c.drawRect(0f, 0f, w, h, paint(Color.argb(90, 220, 230, 255)))
        cloud(c, w * 0.55f, h * 0.24f, h * 0.18f, 120)
        cloud(c, w * 0.82f, h * 0.30f, h * 0.15f, 150)
        if (cyc < 0.11f) {
            val bolt = Path().apply {
                val bx = w * 0.70f; val by = h * 0.34f
                moveTo(bx, by); lineTo(bx - 14 * d, by + 36 * d); lineTo(bx - 2 * d, by + 36 * d)
                lineTo(bx - 16 * d, by + 76 * d); lineTo(bx + 12 * d, by + 28 * d); lineTo(bx, by + 28 * d); lineTo(bx + 10 * d, by); close()
            }
            c.drawPath(bolt, paint(Color.parseColor("#FFF3B0")))
        }
        rain(c, w, h, true)
    }

    private fun snow(c: Canvas, w: Float, h: Float) {
        val p = paint(Color.argb(230, 255, 255, 255))
        for (i in 0 until 55) {
            val sp = 0.25f + rnd(i, 1) * 0.3f
            val yy = ((rnd(i, 2) + t * sp) % 1f) * h
            val xx = rnd(i, 3) * w + sin(t * 1.5f + i) * 10 * d
            c.drawCircle(xx, yy, (1.4f + rnd(i, 4) * 2.2f) * d, p)
        }
    }

    private fun fog(c: Canvas, w: Float, h: Float) {
        val p = paint()
        for (k in 0 until 6) {
            val y = h * (0.18f + k * 0.11f)
            val off = ((t * (0.04f + k * 0.012f) * (if (k % 2 == 0) 1 else -1)) % 1f) * w
            p.color = Color.argb(55 + k * 8, 220, 228, 236)
            for (j in -1..1) c.drawRoundRect(RectF(off + j * w - w * 0.1f, y, off + j * w + w * 0.75f, y + h * 0.06f), h * 0.03f, h * 0.03f, p)
        }
    }

    private fun glints(c: Canvas, sx: Float, w: Float, h: Float) {
        val p = paint(Color.argb(200, 255, 220, 140), Paint.Style.STROKE).apply { strokeWidth = 2f * d; strokeCap = Paint.Cap.ROUND }
        for (i in 0 until 14) {
            val a = (0.5f + 0.5f * sin(t * 3f + i * 1.7f))
            p.alpha = (40 + 200 * a * a).toInt()
            val y = h * (0.83f + rnd(i, 7) * 0.15f)
            val x = sx + (rnd(i, 8) - 0.5f) * w * 0.35f * (0.6f + (y / h - 0.8f) * 3f)
            val len = (6 + rnd(i, 9) * 14) * d
            c.drawLine(x - len / 2, y, x + len / 2, y, p)
        }
    }
}

// ============================================================================================
// Mira hidrometrică: apa se ridică până la cotă, cota mare în stânga, valuri, raze și bule
// ============================================================================================
class MiraView(ctx: Context) : View(ctx) {
    var cota: Int? = null
    var station: String = ""
    /** spațiul de jos ocupat de pastile (px) — mira se estompează deasupra lui */
    var bottomPad = 0f
    private val d = resources.displayMetrics.density
    private var t = 0f
    private var start = 0L
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val RED = Color.rgb(196, 32, 38)
    private val BLK = Color.rgb(22, 22, 24)

    companion object { private var gStart = 0L; private var gCota: Int? = -99999 }

    /** Animația de ridicare a apei pornește o singură dată pentru aceeași cotă (nu la fiecare reîmprospătare). */
    fun set(c: Int?, st: String) {
        if (c != gCota) { gCota = c; gStart = System.currentTimeMillis() }
        start = gStart
        cota = c; station = st; invalidate()
    }

    override fun onMeasure(wm: Int, hm: Int) = setMeasuredDimension(MeasureSpec.getSize(wm), (342 * d).toInt())

    private fun easeOut(x: Float) = if (x <= 0f) 0f else if (x >= 1f) 1f else 1f - (1f - x) * (1f - x) * (1f - x)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (start == 0L) start = System.currentTimeMillis()
        t = (System.currentTimeMillis() - start) / 1000f
        val cv = cota ?: 0
        // fundal
        p.shader = LinearGradient(0f, 0f, 0f, h, Color.rgb(12, 28, 46), Color.rgb(5, 13, 22), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
        val wl = h * 0.59f
        val px = h * 0.0073f            // px pe cm
        fun y(cm: Float) = wl - (cm - cv) * px
        // mira
        val sx = w * 0.665f; val sw = w * 0.17f
        val sBot = h - bottomPad - 6 * d
        c.save(); c.clipRect(sx, 0f, sx + sw, sBot)
        p.shader = LinearGradient(sx, 0f, sx + sw, 0f,
            intArrayOf(Color.rgb(196, 193, 186), Color.rgb(244, 241, 232), Color.rgb(200, 197, 190)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(sx, 0f, sx + sw, sBot, p); p.shader = null
        val cLo = (((cv - (h - wl) / px) / 10).toInt() - 2) * 10
        val cHi = (((cv + wl / px) / 10).toInt() + 2) * 10
        val ew = sw / 2 - 8 * d
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.BOLD); textSize = 14 * d }
        var cm = cLo
        while (cm <= cHi) {
            val col = if (Math.floorMod(cm / 100, 2) == 1 && cm >= 0) RED else BLK
            p.color = col
            val side = Math.floorMod(cm / 10, 2)
            val x0 = if (side == 0) sx + 6 * d else sx + sw / 2 + 2 * d
            if (side == 0) c.drawRect(x0, y(cm + 5f), x0 + ew * 0.28f, y(cm.toFloat()), p)
            else c.drawRect(x0 + ew * 0.72f, y(cm + 5f), x0 + ew, y(cm.toFloat()), p)
            for (j in intArrayOf(0, 2, 4)) c.drawRect(x0, y(cm + j + 1f), x0 + ew, y(cm + j.toFloat()), p)
            txt.color = col
            val label = if (cm >= 0) "${cm / 10}" else "-${-cm / 10}"
            val fx = if (side == 0) sx + sw / 2 + 6 * d else sx + 7 * d
            c.drawText(label, fx, y(cm + 3f), txt)
            p.color = Color.rgb(100, 100, 100); p.strokeWidth = 1f * d
            for (k in 0 until 10) { val yy = y(cm + k.toFloat()); val l = if (k == 5) 8 * d else 4 * d; c.drawLine(sx + sw - l, yy, sx + sw, yy, p) }
            cm += 10
        }
        c.restore()
        // gradații în dreapta
        val sc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(200, 208, 216); textSize = 11 * d; typeface = Theme.REGULAR; strokeWidth = 1f * d }
        cm = cLo
        while (cm <= cHi) {
            val yy = y(cm.toFloat())
            if (yy > 26 * d && yy < sBot - 10 * d) {
                c.drawLine(sx + sw + 4 * d, yy, sx + sw + 12 * d, yy, sc)
                c.drawText("$cm", sx + sw + 16 * d, yy + 4 * d, sc)
            }
            cm += 10
        }
        // estompare sus
        p.shader = LinearGradient(0f, 0f, 0f, 60 * d, Color.rgb(12, 28, 46), Color.argb(0, 12, 28, 46), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, 60 * d, p); p.shader = null
        // apa
        val rise = easeOut(t / 2.4f)
        val lvl = (h + 10 * d) + (wl - (h + 10 * d)) * rise
        fun surf(x: Float, k: Int) = lvl + k * 8 * d + 3.5f * d * sin(x / (95 * d) * 2 * PI.toFloat() + t * 2f + k * 1.3f) + 1.5f * d * sin(x / (36 * d) + t * 3.1f + k)
        val cols = intArrayOf(Color.argb(105, 30, 84, 132), Color.argb(120, 20, 60, 100), Color.argb(150, 10, 34, 60), Color.argb(170, 6, 20, 38))
        for (k in 0 until 4) {
            path.reset(); path.moveTo(0f, h)
            var x = 0f
            while (x <= w + 4 * d) { path.lineTo(x, surf(x, k)); x += 3 * d }
            path.lineTo(w, h); path.close()
            p.color = cols[k]; c.drawPath(path, p)
        }
        // raze de lumină
        for (i in 0 until 5) {
            val x = ((i * 0.2f + 0.08f) * w + 20 * d * sin(t * 0.6f + i))
            val top = surf(x, 0) + 6 * d
            p.shader = LinearGradient(0f, top, 0f, h, Color.argb((30 + 12 * sin(t * 1.3f + i * 2)).toInt().coerceAtLeast(0), 120, 180, 230), Color.argb(0, 120, 180, 230), Shader.TileMode.CLAMP)
            path.reset(); path.moveTo(x - 10 * d, top); path.lineTo(x + 10 * d, top); path.lineTo(x + 45 * d, h); path.lineTo(x - 15 * d, h); path.close()
            c.drawPath(path, p)
        }
        p.shader = null
        // bule
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f * d; p.color = Color.argb(120, 200, 225, 250)
        for (i in 0 until 18) {
            val sp = (20 + (i * 37) % 30) * d
            val range = (h - lvl + 30 * d).coerceAtLeast(1f)
            val yy = h - ((t * sp + i * 97 * d) % range)
            if (yy < surf(0f, 0) + 10 * d) continue
            val xx = ((i * 131 * d) % w) + 4 * d * sin(t * 2 + i)
            c.drawCircle(xx, yy, (1 + i % 4) * d, p)
        }
        // sclipiri
        p.strokeWidth = 1.2f * d; p.strokeCap = Paint.Cap.ROUND
        for (i in 0 until 20) {
            val xx = ((i * 53 * d + t * 15 * d * (if (i % 2 == 0) 1 else -1)) % w + w) % w
            val yy = surf(xx, 0) + 3 * d + ((i * 29) % 35) * d
            val a = (60 + 70 * sin(t * 3 + i)).toInt()
            if (a > 0) { p.color = Color.argb(a, 190, 220, 250); c.drawLine(xx, yy, xx + (7 + (i % 3) * 5) * d, yy, p) }
        }
        // creasta aurie
        p.color = Theme.GOLD_LIGHT; p.strokeWidth = 1.5f * d
        path.reset(); var x = 0f
        while (x <= w + 4 * d) { if (x == 0f) path.moveTo(x, surf(x, 0)) else path.lineTo(x, surf(x, 0)); x += 3 * d }
        c.drawPath(path, p); p.style = Paint.Style.FILL
        // cota mare
        val shown = if (cota == null) "–" else Math.round(-10 + (cv + 10) * rise).toString()
        val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Theme.THIN; textSize = 96 * d }
        val ty = min(surf(0f, 0) - 14 * d, wl - 14 * d)
        c.drawText(shown, 20 * d, ty, big)
        val tw = big.measureText(shown)
        val sm = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.GOLD; typeface = Theme.LIGHT; textSize = 18 * d }
        c.drawText("cm", 26 * d + tw, ty - 10 * d, sm)
        sm.typeface = Theme.MEDIUM; sm.textSize = 11 * d; sm.letterSpacing = 0.08f
        c.drawText("${station.uppercase()} · NIVELUL DUNĂRII", 22 * d, ty - 88 * d, sm)
        // săgeata pe miră
        if (rise > 0.98f) {
            p.color = Theme.GOLD
            path.reset(); path.moveTo(sx - 3 * d, wl); path.lineTo(sx - 13 * d, wl - 6 * d); path.lineTo(sx - 13 * d, wl + 6 * d); path.close()
            c.drawPath(path, p)
        }
        if (isShown) postInvalidateOnAnimation()
    }
}
