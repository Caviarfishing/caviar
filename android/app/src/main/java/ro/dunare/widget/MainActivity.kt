package ro.dunare.widget

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread
import kotlin.math.abs

// Tema ceasului Cota Dunării: bleumarin închis → negru, auriu, valuri animate
private var NAVY = Theme.NAVY
private var GOLD = Theme.GOLD
private val WHITE = Color.WHITE
private val MUTED = Theme.MUTED
private const val TEXT_SCALE = 1.15f
private const val HOOK_URL = "https://hookbaits.ro"
private const val WA_URL = "https://chat.whatsapp.com/KJRearbTLaSFnpuwhGlXqq"
private const val TEST_URL = "https://play.google.com/apps/testing/ro.dunare.widget"
private const val PLAY_URL = "https://play.google.com/store/apps/details?id=ro.dunare.widget"
private const val FORM_URL = "https://docs.google.com/forms/d/e/1FAIpQLSfDHfxVfPLW37T5xGHIJRx-H7B-vuchaFwA7X3j0UMr4dspWQ/formResponse"
private val CARD = Color.parseColor("#14FFFFFF")
private val LINE = Color.parseColor("#22FFFFFF")

private val LIGHT: Typeface = Theme.LIGHT
private val THIN: Typeface = Theme.THIN
private val MEDIUM: Typeface = Theme.MEDIUM
private val REGULAR: Typeface = Theme.REGULAR

/** Cât de des se reîncarcă datele cât timp aplicația e deschisă. */
private const val AUTO_MS = 120_000L

class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private var tab = 0
    /** true = afișăm pagina „Prietenii noștri” */
    private var friends = false
    /** true = afișăm pagina „Ajută-ne să ajungem în Google Play” (doar varianta cu link) */
    private var playHelp = false
    private var selDay = 0
    private var busy = false
    /** Vizualizare temporară după GPS; la redeschidere aplicația revine la locația principală (standard Tulcea). */
    private var gpsMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fmt.loadUnits(this)
        window.statusBarColor = Theme.BG_TOP
        window.navigationBarColor = Theme.BG_BOT

        val frame = FrameLayout(this)
        frame.addView(WaveBackground(this), FrameLayout.LayoutParams(-1, -1))
        // Glisare stânga / dreapta = tabul următor / anterior
        val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x; val dy = e2.y - e1.y
                if (abs(dx) > dp(70) && abs(dx) > abs(dy) * 1.6f && abs(vx) > 600) {
                    val nt = (tab + if (dx < 0) 1 else -1).coerceIn(0, 2)
                    if (nt != tab) { tab = nt; render(); scroll.scrollTo(0, 0) }
                    return true
                }
                return false
            }
        })
        scroll = object : ScrollView(this) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                gd.onTouchEvent(ev)
                return super.dispatchTouchEvent(ev)
            }
        }.apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(90))
        }
        scroll.addView(root)
        frame.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        setContentView(frame)
        // Android 15 desenează aplicația sub bara de stare: păstrăm conținutul sub ceas și deasupra barei de jos
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val (top, bottom) = if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                b.top to b.bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetTop to insets.systemWindowInsetBottom
            }
            v.setPadding(0, top, 0, bottom)
            insets
        }

        // butonul „Înapoi” al telefonului închide pagina Prietenii noștri (Android 13+)
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
            if (friends || playHelp) { friends = false; playHelp = false; render(); scroll.scrollTo(0, 0) } else finish()
        }
        render()
        UpdateWorker.schedule(this)
        maybeAskPlayHelp()

        Places.ensureDefault(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
        refresh()
    }

    /** Când s-au cerut ultima oară datele noi (ca să nu reîncărcăm de două ori la pornire). */
    private var lastRefresh = 0L
    private val autoHandler = android.os.Handler(android.os.Looper.getMainLooper())
    /** Cât timp aplicația e deschisă: reîncarcă datele la fiecare 2 minute, fără să mai apeși ↻. */
    private val autoRefresh = object : Runnable {
        override fun run() {
            if (!isFinishing && System.currentTimeMillis() - lastRefresh >= AUTO_MS - 5_000) refresh()
            autoHandler.postDelayed(this, AUTO_MS)
        }
    }

    override fun onPause() {
        super.onPause()
        autoHandler.removeCallbacks(autoRefresh)
    }

    override fun onResume() {
        super.onResume()
        // la revenirea în aplicație: date noi imediat (dacă au trecut peste 30 s) + reîncărcare automată cât stă deschisă
        if (System.currentTimeMillis() - lastRefresh > 30_000) refresh() else render()
        autoHandler.removeCallbacks(autoRefresh)
        autoHandler.postDelayed(autoRefresh, AUTO_MS)
        if (BuildConfig.FLAVOR == "play") return
        maybeShowActivated()
        thread { if (runCatching { TesterCheck.check(this) }.getOrDefault(false)) runOnUiThread { maybeShowActivated() } }
        // la fiecare deschidere verificăm dacă a apărut o versiune nouă
        thread {
            val before = AppUpdater.pendingUpdateReady(this)
            runCatching { AppUpdater.check(this, 0L) }
            if (!before && AppUpdater.pendingUpdateReady(this)) runOnUiThread { render() }
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (code == 1 && BuildConfig.FLAVOR != "play" && res.any { it == PackageManager.PERMISSION_GRANTED } &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 2)
            return
        }
        if (res.any { it == PackageManager.PERMISSION_GRANTED }) { gpsMode = true; tab = 0 }
        refresh()
    }

    /** Dacă se alege alt loc cât timp se încarcă datele, reîncărcăm imediat după (altfel alegerea se vedea abia la refresh). */
    private var again = false
    /** Numele locului ales, afișat imediat sus, până sosesc datele lui. */
    private var choosing: String? = null

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (friends || playHelp) { friends = false; playHelp = false; render(); scroll.scrollTo(0, 0) } else super.onBackPressed()
    }

    private fun refresh() {
        if (busy) { again = true; render(); return }
        busy = true; again = false; lastRefresh = System.currentTimeMillis(); render()
        thread {
            runCatching { Repo.refresh(this, gpsMode, gpsMode) }
            runCatching { Ranges.fetch(this) }
            runCatching { Stats.ping(this) }
            DunareWidgetProvider.updateAll(this)
            runOnUiThread {
                busy = false
                if (again) refresh() else { choosing = null; render() }
            }
        }
    }

    // =================== Ecran ===================

    private fun render() {
        val cfg = RemoteConfig.get(this)
        GOLD = cfg.gold
        Fishing.veryGood = cfg.veryGood; Fishing.good = cfg.good
        root.removeAllViews()
        if (friends) { friendsPage(); return }
        if (playHelp) { playHelpPage(); return }
        val s = Repo.load(this)
        topBar(s)
        updateBanner()
        tabs()
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(content)
        if (s == null) {
            content.addView(text("Se încarcă datele…", 15f, MUTED, LIGHT).apply { setPadding(0, dp(24), 0, 0) })
        } else when (tab) {
            0 -> tabCota(s)
            1 -> tabWeather(s)
            else -> tabFishing(s)
        }
        if (cfg.announcement.isNotBlank()) content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12))
            background = glass(18)
            addView(text(cfg.announcement, 14f, WHITE, REGULAR))
        }, 0, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        playHelpButton()
        releaseBanner(cfg)
        val (_, name) = currentVersion()
        root.addView(text("Caviar Weather $name", 11f, MUTED, LIGHT).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0) }, matchWrap())
    }

    /** Sus: sigla mică, numele, locația (atinge pentru schimbare) și reîmprospătare. */
    private fun topBar(s: Snapshot?) {
        val r = row().apply { setPadding(0, dp(4), 0, dp(6)) }
        r.addView(ImageView(this).apply {
            setImageResource(R.drawable.logo)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(2), GOLD) }
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }, LinearLayout.LayoutParams(dp(54), dp(54)))
        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
        mid.addView(text("CAVIAR WEATHER", 12f, GOLD, MEDIUM).apply { letterSpacing = 0.15f })
        mid.addView(text((if (gpsMode) "◉ " else "") + (choosing ?: s?.placeName ?: "Locație") + "  ▾", 18f, WHITE, REGULAR).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        mid.addView(text(if (s != null) "actualizat ${Fmt.dateTime(s.updatedAt)}" else "se încarcă…", 11f, MUTED, LIGHT))
        mid.setOnClickListener { pickDanube() }
        r.addView(mid, LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(text(if (busy) "…" else "↻", 24f, GOLD, LIGHT).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(CARD); setStroke(dp(1), Theme.withAlpha(Theme.GOLD, 120)) }
            contentDescription = "Actualizează datele"
            setOnClickListener { refresh() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(r, matchWrap())
    }

    /** Mesaj în aplicație când e descărcată o versiune nouă — o singură atingere pentru instalare. */
    private fun updateBanner() {
        if (BuildConfig.FLAVOR == "play" || !AppUpdater.pendingUpdateReady(this)) return
        val b = row().apply {
            setPadding(dp(16), dp(12), dp(12), dp(12))
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Theme.withAlpha(Theme.GOLD, 70), Theme.withAlpha(Theme.GOLD, 25))).apply {
                cornerRadius = dp(20).toFloat(); setStroke(dp(1), GOLD)
            }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text("Versiune nouă disponibilă", 15f, WHITE, MEDIUM))
        col.addView(text("Durează câteva secunde", 12f, MUTED, LIGHT))
        b.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        b.addView(text("Instalează", 14f, Theme.BG_BOT, MEDIUM).apply {
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply { setColor(GOLD); cornerRadius = dp(18).toFloat() }
        })
        b.setOnClickListener {
            AppUpdater.installIntent(this)?.let { i -> runCatching { startActivity(i) }.onFailure { toast("Nu am putut deschide instalarea") } }
        }
        root.addView(b, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun currentVersion(): Pair<Int, String> = runCatching {
        val pi = packageManager.getPackageInfo(packageName, 0)
        @Suppress("DEPRECATION") val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else pi.versionCode
        code to (pi.versionName ?: "")
    }.getOrDefault(0 to "")

    /** Butonul de jos: „Prietenii noștri” — deschide pagina cu prietenii și comunitatea. */
    private fun releaseBanner(@Suppress("UNUSED_PARAMETER") cfg: AppConfig) {
        val b = row().apply {
            setPadding(dp(14), dp(14), dp(18), dp(14))
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#1B3554"), Color.parseColor("#0F2236"))).apply {
                cornerRadius = dp(26).toFloat(); setStroke(dp(1), GOLD)
            }
            elevation = dp(4).toFloat()
        }
        b.addView(text("🤝", 22f, WHITE, REGULAR).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#2EC9A04B")) }
        }, LinearLayout.LayoutParams(dp(50), dp(50)).apply { marginEnd = dp(14) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text("Prietenii noștri", 16f, WHITE, MEDIUM))
        col.addView(text("Momeli, pescuit, cazare și comunitatea pescarilor", 12f, Color.parseColor("#C9D6E3"), LIGHT).apply { setPadding(0, dp(3), 0, 0) })
        b.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        b.addView(text("›", 26f, GOLD, LIGHT).apply { setPadding(dp(8), 0, 0, 0) })
        b.setOnClickListener { friends = true; render(); scroll.scrollTo(0, 0) }
        root.addView(b, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
    }

    private data class Friend(val img: Int, val name: String, val sub: String, val url: String)

    /** Pagina „Prietenii noștri”: liste compacte, cu sigla, numele și linkul fiecăruia. */
    private fun friendsPage() {
        root.addView(text("‹ Înapoi", 16f, GOLD, REGULAR).apply {
            setPadding(0, dp(8), dp(20), dp(8)); setOnClickListener { friends = false; render(); scroll.scrollTo(0, 0) }
        })
        root.addView(text("Prietenii noștri", 24f, WHITE, REGULAR).apply { setPadding(0, dp(6), 0, 0) })
        root.addView(text("Recomandați de Caviar Fishing", 13f, MUTED, LIGHT))
        fun section(title: String, items: List<Friend>) {
            root.addView(text(title, 12f, GOLD, MEDIUM).apply { letterSpacing = 0.15f; setPadding(0, dp(18), 0, dp(8)) })
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.parseColor("#1AFFFFFF"), Color.parseColor("#0AFFFFFF"))).apply {
                    cornerRadius = dp(22).toFloat(); setStroke(dp(1), Theme.withAlpha(Theme.GOLD, 140))
                }
            }
            items.forEachIndexed { i, f ->
                if (i > 0) box.addView(View(this).apply { setBackgroundColor(Color.parseColor("#14FFFFFF")) }, LinearLayout.LayoutParams(-1, 1))
                val r = row().apply { setPadding(dp(10), dp(10), dp(14), dp(10)); setOnClickListener { open(f.url) } }
                r.addView(ImageView(this).apply {
                    setImageResource(f.img); scaleType = ImageView.ScaleType.CENTER_CROP
                    background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setStroke(dp(1), Theme.withAlpha(Theme.GOLD, 90)) }
                    clipToOutline = true
                }, LinearLayout.LayoutParams(dp(72), dp(48)).apply { marginEnd = dp(12) })
                val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                c.addView(text(f.name, 16f, WHITE, MEDIUM).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                c.addView(text(f.sub, 12.5f, MUTED, LIGHT).apply { setPadding(0, dp(2), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                r.addView(c, LinearLayout.LayoutParams(0, -2, 1f))
                r.addView(text("›", 22f, GOLD, LIGHT))
                box.addView(r, matchWrap())
            }
            root.addView(box, matchWrap())
        }
        section("CAVIAR FISHING", listOf(
            Friend(R.drawable.p_caviar, "Caviar Fishing", "Urmărește-ne pe TikTok", "https://www.tiktok.com/@caviar_fishing")
        ))
        section("MOMELI ȘI PESCUIT", listOf(
            Friend(R.drawable.p_hook, "Hook", "Carp Baits by Genes", "https://hookbaits.ro/"),
            Friend(R.drawable.p_baltacul, "Baltacul", "Canal YouTube", "https://youtube.com/@baltacul"),
            Friend(R.drawable.p_hoinar, "Hoinarul Deltei", "Canal YouTube", "https://youtube.com/@hoinarul.deltei")
        ))
        section("CAZARE ÎN DELTĂ", listOf(
            Friend(R.drawable.p_timona, "Pensiunea Timona", "Cazare în Delta Dunării", "https://www.facebook.com/share/1CNkVUG5ck/")
        ))
        root.addView(text("COMUNITATE", 12f, GOLD, MEDIUM).apply { letterSpacing = 0.15f; setPadding(0, dp(18), 0, dp(8)) })
        val wa = row().apply {
            setPadding(dp(10), dp(10), dp(16), dp(10))
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#1FAF5A"), Color.parseColor("#0E7C66"))).apply { cornerRadius = dp(20).toFloat(); setStroke(dp(1), GOLD) }
            setOnClickListener { open(WA_URL) }
        }
        wa.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_chat); setPadding(dp(11), dp(11), dp(11), dp(11))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#33FFFFFF")) }
        }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) })
        val wc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wc.addView(text("Comunitatea pescarilor", 16f, WHITE, MEDIUM))
        wc.addView(text("Grup WhatsApp · Dunăre", 12.5f, Color.parseColor("#D8F5E3"), LIGHT))
        wa.addView(wc, LinearLayout.LayoutParams(0, -2, 1f))
        wa.addView(text("›", 22f, WHITE, LIGHT))
        root.addView(wa, matchWrap())
    }

    // =================== Ajută-ne să ajungem în Google Play (doar varianta cu link) ===================

    private fun helpPrefs() = getSharedPreferences("playhelp", MODE_PRIVATE)

    /** Fereastra „Îți este utilă?” — doar în varianta cu link; de la a doua deschidere, apoi cel mult o dată la 3 zile. */
    private fun maybeAskPlayHelp() {
        if (BuildConfig.FLAVOR == "play") return
        val p = helpPrefs()
        if (p.getBoolean("done", false) || p.getBoolean("sent", false)) return
        val opens = p.getInt("opens", 0) + 1
        p.edit().putInt("opens", opens).apply()
        val now = System.currentTimeMillis()
        if (opens < 2 || now - p.getLong("last", 0L) < 3L * 24 * 3600 * 1000) return
        p.edit().putLong("last", now).apply()
        root.postDelayed({ if (!isFinishing) showPlayHelpDialog() }, 1500)
    }

    private fun showPlayHelpDialog() {
        val d = android.app.Dialog(this)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(22), dp(22), dp(16))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#1B3554"), Color.parseColor("#0B1A2B"))).apply {
                cornerRadius = dp(26).toFloat(); setStroke(dp(1), GOLD)
            }
        }
        box.addView(ImageView(this).apply {
            setImageResource(R.drawable.logo)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(2), GOLD) }
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }, LinearLayout.LayoutParams(dp(64), dp(64)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        box.addView(text("Îți este utilă aplicația?", 20f, WHITE, MEDIUM).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0) }, matchWrap())
        box.addView(text("Ajută-ne să o activăm în Google Play! Avem nevoie de testeri timp de 14 zile. Durează un minut.",
            14f, Color.parseColor("#C9D6E3"), LIGHT).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(16)) }, matchWrap())
        box.addView(text("Vreau să ajut", 16f, Theme.BG_BOT, MEDIUM).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(13), 0, dp(13))
            background = GradientDrawable().apply { setColor(GOLD); cornerRadius = dp(22).toFloat() }
            setOnClickListener { d.dismiss(); playHelp = true; render(); scroll.scrollTo(0, 0) }
        }, matchWrap())
        val r = row().apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) }
        r.addView(text("Mai târziu", 14f, MUTED, REGULAR).apply { setPadding(dp(14), dp(8), dp(14), dp(8)); setOnClickListener { d.dismiss() } })
        r.addView(text("Nu mai arăta", 14f, MUTED, REGULAR).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { helpPrefs().edit().putBoolean("done", true).apply(); d.dismiss() }
        })
        box.addView(r, matchWrap())
        d.setContentView(box)
        d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        d.window?.setLayout((resources.displayMetrics.widthPixels * 0.88f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        d.show()
    }

    /** Fereastra mare „Acum ești tester autorizat!” — apare după ce verificarea din oră în oră l-a adăugat în Google Play. */
    private var activatedDialog: android.app.Dialog? = null
    private fun maybeShowActivated() {
        if (BuildConfig.FLAVOR == "play" || !helpPrefs().getBoolean("showActivated", false)) return
        if (activatedDialog?.isShowing == true || isFinishing) return
        val d = android.app.Dialog(this); activatedDialog = d
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(28), dp(24), dp(18))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#1B3554"), Color.parseColor("#0B1A2B"))).apply {
                cornerRadius = dp(28).toFloat(); setStroke(dp(2), GOLD)
            }
        }
        box.addView(text("🎉", 54f, WHITE, REGULAR).apply { gravity = Gravity.CENTER }, matchWrap())
        box.addView(text("Acum ești tester autorizat!", 24f, WHITE, MEDIUM).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) }, matchWrap())
        box.addView(text("Te-am adăugat în lista de testeri Caviar Weather din Google Play. Mai e un singur pas: confirmă în Google Play.",
            15f, Color.parseColor("#C9D6E3"), LIGHT).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(20)) }, matchWrap())
        box.addView(text("Apasă aici pentru confirmare", 17f, Theme.BG_BOT, MEDIUM).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(16))
            background = GradientDrawable().apply { setColor(GOLD); cornerRadius = dp(24).toFloat() }
            setOnClickListener {
                helpPrefs().edit().putBoolean("showActivated", false).apply(); d.dismiss(); open(TEST_URL)
            }
        }, matchWrap())
        box.addView(text("În Google Play apasă „Devino tester”, apoi instalează aplicația de acolo (Dezinstalează → Instalează).",
            12.5f, MUTED, LIGHT).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0) }, matchWrap())
        box.addView(text("Mai târziu", 14f, MUTED, REGULAR).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(4)); setOnClickListener { d.dismiss() }
        }, matchWrap())
        d.setContentView(box)
        d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        d.window?.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        d.show()
    }

    /** Butonul de jos (doar varianta cu link): „Ajută-ne să ajungem în Google Play”. */
    private fun playHelpButton() {
        if (BuildConfig.FLAVOR == "play") return
        val b = row().apply {
            setPadding(dp(14), dp(14), dp(18), dp(14))
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Theme.withAlpha(Theme.GOLD, 70), Theme.withAlpha(Theme.GOLD, 22))).apply {
                cornerRadius = dp(26).toFloat(); setStroke(dp(1), GOLD)
            }
            elevation = dp(4).toFloat()
        }
        b.addView(text("▶", 20f, GOLD, REGULAR).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#2EC9A04B")) }
        }, LinearLayout.LayoutParams(dp(50), dp(50)).apply { marginEnd = dp(14) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text("Ajută-ne să ajungem în Google Play", 16f, WHITE, MEDIUM))
        col.addView(text("Devino tester · durează un minut", 12f, Color.parseColor("#C9D6E3"), LIGHT).apply { setPadding(0, dp(3), 0, 0) })
        b.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        b.addView(text("›", 26f, GOLD, LIGHT).apply { setPadding(dp(8), 0, 0, 0) })
        b.setOnClickListener { playHelp = true; render(); scroll.scrollTo(0, 0) }
        root.addView(b, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
    }

    /** Pagina cu pașii: adresa Gmail → devino tester → instalează din Google Play. */
    private fun playHelpPage() {
        root.addView(text("‹ Înapoi", 16f, GOLD, REGULAR).apply {
            setPadding(0, dp(8), dp(20), dp(8)); setOnClickListener { playHelp = false; render(); scroll.scrollTo(0, 0) }
        })
        root.addView(text("Ajută-ne să ajungem în Google Play", 22f, WHITE, REGULAR).apply { setPadding(0, dp(6), 0, 0) })
        root.addView(text("Caviar Weather are nevoie de testeri timp de 14 zile ca să apară în Google Play pentru toți pescarii. Mulțumim!",
            13.5f, Color.parseColor("#C9D6E3"), LIGHT).apply { setPadding(0, dp(6), 0, dp(4)) })
        fun step(n: String, title: String, sub: String, body: LinearLayout.() -> Unit) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14))
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.parseColor("#1AFFFFFF"), Color.parseColor("#0AFFFFFF"))).apply {
                    cornerRadius = dp(22).toFloat(); setStroke(dp(1), Theme.withAlpha(Theme.GOLD, 140))
                }
            }
            val r = row()
            r.addView(text(n, 16f, Theme.BG_BOT, MEDIUM).apply {
                gravity = Gravity.CENTER; background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(GOLD) }
            }, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(12) })
            r.addView(text(title, 16f, WHITE, MEDIUM), LinearLayout.LayoutParams(0, -2, 1f))
            box.addView(r, matchWrap())
            box.addView(text(sub, 13f, MUTED, LIGHT).apply { setPadding(0, dp(8), 0, dp(10)) })
            box.body()
            root.addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        }
        fun goldBtn(t: String, onClick: () -> Unit) = text(t, 15f, Theme.BG_BOT, MEDIUM).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(12))
            background = GradientDrawable().apply { setColor(GOLD); cornerRadius = dp(20).toFloat() }
            setOnClickListener { onClick() }
        }
        step("1", "Trimite-ne adresa ta de Gmail", "Contul Google cu care intri în Play Store pe telefonul tău.") {
            val et = android.widget.EditText(this@MainActivity).apply {
                hint = "adresa@gmail.com"; setHintTextColor(MUTED); setTextColor(WHITE); textSize = 16f
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                setText(helpPrefs().getString("mail", "")); isSingleLine = true
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = GradientDrawable().apply { setColor(Color.parseColor("#22000000")); cornerRadius = dp(16).toFloat(); setStroke(dp(1), LINE) }
            }
            addView(et, matchWrap())
            addView(goldBtn(if (helpPrefs().getBoolean("sent", false)) "Trimisă ✓ (poți retrimite)" else "Trimite adresa") {
                val m = et.text.toString().trim()
                if (!android.util.Patterns.EMAIL_ADDRESS.matcher(m).matches()) { toast("Scrie o adresă de email corectă"); return@goldBtn }
                helpPrefs().edit().putString("mail", m).putBoolean("activated", false).apply()
                toast("Se trimite…")
                thread {
                    val ok = runCatching {
                        val c = java.net.URL(FORM_URL).openConnection() as java.net.HttpURLConnection
                        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15000; c.readTimeout = 15000
                        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                        c.outputStream.use { it.write(("entry.798304290=" + java.net.URLEncoder.encode(m, "UTF-8")).toByteArray()) }
                        val code = c.responseCode; c.disconnect(); code in 200..399
                    }.getOrDefault(false)
                    runOnUiThread {
                        if (ok) { helpPrefs().edit().putBoolean("sent", true).apply(); toast("Gata! Primești o notificare când ești activat."); render() }
                        else toast("Nu s-a putut trimite. Verifică internetul și încearcă din nou.")
                    }
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        step("2", "Devino tester", "Te adăugăm automat. Când ești activat primești o notificare și o fereastră — apeși și confirmi în Google Play („Devino tester”).") {
            addView(goldBtn("Devino tester") { open(TEST_URL) }, matchWrap())
        }
        step("3", "Înlocuiește aplicația cu cea din Google Play",
            "Varianta pe care o ai acum (de pe link) nu se poate actualiza din Google Play, chiar dacă Google spune că o poți păstra.\n\n" +
            "• Apasă butonul de mai jos — se deschide Google Play\n• Apasă „Dezinstalează”\n• Apoi apasă „Instalează”\n\nLocurile salvate trebuie puse din nou.") {
            addView(goldBtn("Deschide Google Play") { open(PLAY_URL) }, matchWrap())
        }
        step("4", "Păstreaz-o 14 zile", "Deschide aplicația din când în când. Nu ieși din program în aceste 14 zile.") {}
        root.addView(text("Mulțumim că ne ajuți! 🎣", 14f, GOLD, REGULAR).apply { gravity = Gravity.CENTER; setPadding(0, dp(18), 0, 0) }, matchWrap())
        helpPrefs().edit().putBoolean("done", true).apply()
    }

    private fun open(url: String) {
        // aplicația externă (TikTok, YouTube, WhatsApp) se deschide în fereastra ei, nu în interiorul Caviar Weather;
        // la „Înapoi” revii în Caviar Weather, iar Caviar nu mai rămâne cu TikTok-ul agățat în el
        runCatching {
            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
            .onFailure { toast("Nu am putut deschide linkul") }
    }

    /** Taburi tip „pastilă”; se poate și glisa stânga/dreapta. */
    private fun tabs() {
        val names = listOf("Cota", "Vremea", "Pescuit")
        val bar = row().apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(26).toFloat(); setStroke(dp(1), LINE) }
        }
        names.forEachIndexed { i, n ->
            val sel = i == tab
            val t = text(n, 15f, if (sel) Theme.BG_BOT else MUTED, if (sel) MEDIUM else REGULAR).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(48); isSelected = sel
                setPadding(0, dp(9), 0, dp(9))
                if (sel) background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Theme.GOLD_LIGHT, GOLD)).apply { cornerRadius = dp(22).toFloat() }
                setOnClickListener { tab = i; render(); scroll.scrollTo(0, 0) }
            }
            bar.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
    }

    // ---------- Tab: Cota ----------

    private fun tabCota(s: Snapshot) {
        // cardul cu mira: apa se ridică până la cotă; pastilele stau jos, peste apă
        val gc = FrameLayout(this).apply {
            background = glass(26); clipToOutline = true
        }
        gc.addView(MiraView(this).apply { set(s.cota, s.station ?: "Dunărea"); bottomPad = dp(64).toFloat() }, FrameLayout.LayoutParams(-1, -2))
        val pills = row()
        val v = s.variatie
        pills.addView(pill("24 ore", if (v == null) "–" else "${Fmt.arrowCm(v)} ${Fmt.signedInt(v)} cm",
            when { v == null -> WHITE; v > 0 -> Theme.BLUE; v < 0 -> Theme.ORANGE; else -> WHITE }), LinearLayout.LayoutParams(0, -2, 1f))
        pills.addView(pill("Apa", "${Fmt.d1(s.waterTemp)}°C", WHITE), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        pills.addView(pressPill(s), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        gc.addView(pills, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { leftMargin = dp(10); rightMargin = dp(10); bottomMargin = dp(10) })
        content.addView(gc, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        // prognoza AFDJ pe 5 zile (azi + următoarele), cu valorile scrise
        val pts = mutableListOf<Pair<String, Double?>>()
        pts.add("Azi" to s.cota?.toDouble())
        s.days.drop(1).take(5).forEach { d -> pts.add(Fmt.dayShort(d.date) to d.levelCm?.toDouble()) }
        if (pts.drop(1).any { it.second != null }) card("Prognoză nivel AFDJ") { c ->
            c.addView(LineChartView(this).apply {
                labels = pts.map { it.first }
                series = listOf(LineChartView.Series(pts.map { it.second }, GOLD, "", colorByToday = true))
            }, matchWrap())
            val last = pts.lastOrNull { it.second != null }?.second
            val first = pts.first().second
            val n = pts.count { it.second != null } - 1
            if (last != null && first != null && n > 0) {
                val diff = Math.round(last - first).toInt()
                val (t, col) = when {
                    diff >= 5 -> "în creștere (${Fmt.signedInt(diff)} cm)" to Theme.BLUE
                    diff <= -5 -> "în scădere (${Fmt.signedInt(diff)} cm)" to Theme.ORANGE
                    else -> "stabil" to WHITE
                }
                c.addView(row().apply {
                    setPadding(0, dp(6), 0, 0)
                    addView(text("Următoarele $n zile: ", 13f, MUTED, LIGHT))
                    addView(text(t, 13f, col, MEDIUM))
                })
            }
            c.addView(text("Sursa: AFDJ Galați, ${s.measuredDate ?: ""}", 11f, MUTED, LIGHT).apply { setPadding(0, dp(6), 0, 0) })
        }

        card("Pescuit crap · azi") { c ->
            val sc = s.fishScore
            val info = sc?.let { "${Fishing.label(it)}   $it/100" } ?: "Scor indisponibil"
            c.addView(text(info, 18f, WHITE, MEDIUM))
            c.addView(text("Vezi prognoza de pescuit  ›", 15f, Theme.GOLD_LIGHT, MEDIUM).apply {
                minimumHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
                setOnClickListener { tab = 2; render(); scroll.scrollTo(0, 0) }
            }, matchWrap())
        }
        if (s.errors.isNotEmpty()) {
            content.addView(text("Unele surse nu au răspuns: " + s.errors.joinToString("; "), 11f, MUTED, LIGHT).apply {
                setPadding(0, dp(12), 0, 0)
            })
        }
    }

    private fun tabFishing(s: Snapshot) {
        val forecast = s.days.take(6)
        val best = forecast.indices.filter { forecast[it].fishScore != null }
            .maxByOrNull { forecast[it].fishScore ?: -1 }
        card("Pescuit crap · azi") { c ->
            val score = s.fishScore
            c.addView(text(score?.let { "$it / 100" } ?: "Fără scor", 36f, WHITE, MEDIUM))
            c.addView(text(score?.let { "Condiții " + Fishing.label(it).lowercase() } ?: "Date insuficiente", 17f, Theme.GOLD_LIGHT, REGULAR))
            c.addView(scoreBar(score), LinearLayout.LayoutParams(-1, dp(7)).apply { topMargin = dp(12) })
            if (best != null && forecast.size > 1) {
                val name = if (best == 0) "Azi" else dayLong(forecast[best].date)
                c.addView(text("Scor maxim · $name · ${forecast[best].fishScore}/100", 15f, WHITE, MEDIUM).apply {
                    setPadding(0, dp(16), 0, 0)
                })
            }
        }
        if (forecast.isNotEmpty()) card("Prognoză pe zile") { c ->
            forecast.forEachIndexed { i, d ->
                val name = if (i == 0) "Azi" else dayLong(d.date)
                val item = row().apply {
                    minimumHeight = dp(50)
                    setOnClickListener { selDay = i; tab = 1; render()
                        scroll.post { if (tab == 1) scroll.scrollTo(0, content.top + (content.getChildAt(3)?.top ?: 0)) }
                    }
                }
                item.addView(text(name, 14f, WHITE, REGULAR), LinearLayout.LayoutParams(0, -2, 1.5f))
                item.addView(scoreBar(d.fishScore), LinearLayout.LayoutParams(0, dp(6), 1f))
                item.addView(text(d.fishScore?.let { "   $it  ›" } ?: "   –  ›", 16f, if (i == best) Theme.GOLD_LIGHT else WHITE, MEDIUM))
                c.addView(item, matchWrap())
            }
        }
        card("Ce influențează scorul de azi") { c ->
            s.fishReasons.forEach { reason ->
                val good = reason.startsWith("+"); val bad = reason.startsWith("−")
                val rr = row().apply { setPadding(0, dp(4), 0, dp(4)); gravity = Gravity.TOP }
                rr.addView(View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (good) Theme.GREEN else if (bad) Theme.RED else MUTED)
                    }
                }, LinearLayout.LayoutParams(dp(6), dp(6)).apply { topMargin = dp(8); marginEnd = dp(10) })
                rr.addView(text(reason.drop(2), 14f, WHITE, LIGHT), LinearLayout.LayoutParams(0, -2, 1f))
                c.addView(rr, matchWrap())
            }
            c.addView(kv("Apa", s.turbidityText, valueColor = when (s.turbidityLevel) {
                2 -> Theme.RED; 1 -> Color.parseColor("#FFCA28"); else -> WHITE }))
        }

        if (s.errors.isNotEmpty()) content.addView(text("Date parțiale · " + s.errors.joinToString(), 13f, MUTED, REGULAR))
    }

    private fun pressArrow(t: String?): String? {
        val x = t?.lowercase() ?: return null
        return when { "cre" in x || "urc" in x -> "▲"; "scad" in x || "scăd" in x || "coboar" in x -> "▼"; else -> "▬" }
    }

    // ---------- Tab: Vremea ----------

    private fun tabWeather(s: Snapshot) {
        val today = s.days.firstOrNull()
        content.addView(WeatherSceneView(this).apply {
            kind = WeatherSceneView.kindOf(s.conditionNow)
            night = WeatherSceneView.isNight()
            temp = "${Fmt.d0(s.airTemp)}°"
            line1 = Fmt.condName(s.conditionNow)
            line2 = "max ${Fmt.d0(today?.tMax)}° · min ${Fmt.d0(today?.tMin)}°"
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        val pills = row()
        pills.addView(pill("Vânt", "${Fmt.d0(s.windNow)} km/h ${Fmt.dir(s.windDirNow)}", WHITE), LinearLayout.LayoutParams(0, -2, 1f))
        pills.addView(pill("Rafale", "${Fmt.d0(s.gustNow)} km/h", WHITE), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        pills.addView(pressPill(s), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        content.addView(pills, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        if (s.days.isEmpty()) {
            content.addView(text("Prognoza nu e disponibilă acum. Apasă ↻.", 14f, MUTED, LIGHT).apply { setPadding(0, dp(20), 0, 0) })
            return
        }
        val days = s.days.take(5)
        card("Temperaturi 5 zile") { c ->
            c.addView(LineChartView(this).apply {
                labels = days.mapIndexed { i, d -> if (i == 0) "Azi" else Fmt.dayShort(d.date) }
                series = listOf(
                    LineChartView.Series(days.map { it.tMax }, GOLD, "°"),
                    LineChartView.Series(days.map { it.tMin }, Theme.BLUE, "°")
                )
            }, matchWrap())
            c.addView(text("Ploaie azi: ${Fmt.d1(today?.precip ?: 0.0)} mm", 13f, MUTED, LIGHT).apply { setPadding(0, dp(6), 0, 0) })
        }
        if (selDay >= s.days.size) selDay = 0

        // Selectorul de zile (pastile translucide)
        val chips = row().apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(24).toFloat() }
        }
        s.days.forEachIndexed { i, d ->
            val sel = i == selDay
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(8), 0, dp(8))
                if (sel) background = GradientDrawable().apply {
                    setColor(Color.parseColor("#30FFFFFF")); cornerRadius = dp(20).toFloat(); setStroke(dp(1), GOLD)
                }
                setOnClickListener { selDay = i; render() }
            }
            col.addView(text(if (i == 0) "Azi" else Fmt.dayShort(d.date), 13f, if (sel) WHITE else MUTED, if (sel) MEDIUM else REGULAR).apply { gravity = Gravity.CENTER })
            col.addView(text(Fmt.condEmoji(d.condition), 14f, WHITE, REGULAR).apply { gravity = Gravity.CENTER })
            col.addView(View(this).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Fishing.color(d.fishScore)) } },
                LinearLayout.LayoutParams(dp(7), dp(7)).apply { topMargin = dp(4) })
            chips.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(2); marginEnd = dp(2) })
        }
        content.addView(chips, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        // Detaliile zilei alese
        val d = s.days[selDay]
        card(if (selDay == 0) "Azi" else dayLong(d.date)) { c ->
            val top = row()
            top.addView(text(Fmt.condEmoji(d.condition), 34f, WHITE, REGULAR).apply { setPadding(0, 0, dp(12), 0) })
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            t.addView(text(Fmt.condName(d.condition), 17f, WHITE, REGULAR))
            t.addView(text("${Fmt.d0(d.tMax)}° / ${Fmt.d0(d.tMin)}°", 15f, MUTED, LIGHT))
            top.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            c.addView(top, matchWrap())
            c.addView(text("Condiții pescuit crap", 12f, MUTED, LIGHT).apply { setPadding(0, dp(12), 0, dp(2)) })
            c.addView(row().apply {
                addView(text(Fishing.label(d.fishScore).lowercase().replaceFirstChar { it.uppercase() }, 17f, WHITE, REGULAR), LinearLayout.LayoutParams(0, -2, 1f))
                addView(text(d.fishScore?.let { "$it/100" } ?: "", 14f, Fishing.color(d.fishScore), MEDIUM))
            }, matchWrap())
            c.addView(scoreBar(d.fishScore), LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(6) })
            c.addView(View(this).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(-1, 1).apply { topMargin = dp(12); bottomMargin = dp(6) })
            c.addView(kv("Vânt maxim", "${Fmt.d0(d.windMax)} km/h"))
            c.addView(kv("Bate dinspre", Fmt.dir(d.windDir)))
            c.addView(kv("Rafale", "${Fmt.d0(d.gustMax)} km/h"))
            c.addView(kv("Presiune", Fmt.pres(d.pressure)))
            c.addView(kv("Precipitații", "${Fmt.d1(d.precip ?: 0.0)} mm"))
            c.addView(kv("Apă murdară", d.turbPct?.let { "${d.turbText} · $it%" } ?: "–",
                valueColor = when { (d.turbPct ?: 0) >= 60 -> Theme.RED; (d.turbPct ?: 0) >= 30 -> Color.parseColor("#FFCA28"); else -> WHITE }))
            c.addView(kv("Nivel Dunăre", (d.levelCm?.let { "$it cm " } ?: "") +
                when (d.levelTrend) { 1 -> "▲ crește"; -1 -> "▼ scade"; 0 -> "▬ staționar"; else -> "–" }))
            c.addView(text("Medie din ${d.sources} modele meteo · nivel: prognoza AFDJ", 11f, MUTED, LIGHT).apply { setPadding(0, dp(8), 0, 0) })
        }
        if (s.nowSources.isNotEmpty())
            content.addView(text("Acum: ${s.nowSources.joinToString(", ")}", 11f, MUTED, LIGHT).apply { setPadding(dp(4), dp(10), 0, 0) })
    }

    // pastila „Presiune”: atingere = comuta hPa / mmHg (salvat), apoi redeseneaza aplicatia si widgetul
    private fun pressPill(s: Snapshot) = pill("Presiune", Fmt.pres(s.pressureNow), WHITE, pressArrow(s.pressureTrendText)).apply {
        isClickable = true
        setOnClickListener {
            Fmt.togglePressure(this@MainActivity)
            render()
            DunareWidgetProvider.updateAll(this@MainActivity)
        }
    }

    private fun pill(label: String, value: String, color: Int, badge: String? = null) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        setPadding(dp(6), dp(9), dp(6), dp(9))
        background = GradientDrawable().apply { setColor(Color.parseColor("#E0102032")); cornerRadius = dp(18).toFloat(); setStroke(dp(1), Color.parseColor("#345469")) }
        addView(text(label.uppercase(), 10f, GOLD, MEDIUM).apply { letterSpacing = 0.08f; gravity = Gravity.CENTER })
        addView(text((badge?.let { "$it " } ?: "") + value, 14f, color, REGULAR).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
    }

    private fun scoreBar(sc: Int?) = FrameLayout(this).apply {
        background = GradientDrawable().apply { setColor(LINE); cornerRadius = dp(3).toFloat() }
        val f = ((sc ?: 0).coerceIn(0, 100)) / 100f
        addView(View(this@MainActivity).apply {
            background = GradientDrawable().apply { setColor(Fishing.color(sc)); cornerRadius = dp(3).toFloat() }
        }, FrameLayout.LayoutParams(0, -1))
        post { getChildAt(0).layoutParams = FrameLayout.LayoutParams((width * f).toInt(), -1); requestLayout() }
    }

    private fun glass(radius: Int) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.parseColor("#142E43"), Color.parseColor("#0C2032"))).apply {
        cornerRadius = dp(radius).toFloat(); setStroke(dp(1), Color.parseColor("#294457"))
    }

    // ---------- Tab: Locații ----------

    private fun tabPlaces() {
        val activeName = if (gpsMode) null else Places.activeName(this)
        val saved = Repo.loadSaved(this)
        card("Locația afișată la deschidere") { c ->
            c.addView(placeRow("Locul unde sunt acum (GPS)", null, gpsMode, Repo.load(this).takeIf { gpsMode }) {
                useGpsNow()
            })
            Places.load(this).forEach { sp ->
                c.addView(View(this).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(-1, 1))
                val snap = saved.firstOrNull { it.placeName == sp.name }
                val v = placeRow(sp.name, sp, activeName == sp.name, snap) { gpsMode = false; Places.setActive(this, sp.name); refresh() }
                v.setOnLongClickListener {
                    AlertDialog.Builder(this).setTitle("Ștergi ${sp.name}?")
                        .setPositiveButton("Șterge") { _, _ -> Places.remove(this, sp.name); render() }
                        .setNegativeButton("Renunță", null).show()
                    true
                }
                c.addView(v, matchWrap())
            }
            c.addView(text("Atinge un loc ca să-l faci principal (rămâne la redeschidere). GPS-ul e doar pentru acum. Ține apăsat ca să ștergi.", 11f, MUTED, LIGHT).apply {
                setPadding(0, dp(10), 0, 0)
            })
        }
        val r = row().apply { setPadding(0, dp(12), 0, 0) }
        r.addView(outlineButton("Adaugă locul unde sunt") { saveCurrent() }, LinearLayout.LayoutParams(0, dp(54), 1f).apply { marginEnd = dp(6) })
        r.addView(outlineButton("Adaugă loc din Deltă") { pickPreset() }, LinearLayout.LayoutParams(0, dp(54), 1f).apply { marginStart = dp(6) })
        content.addView(r, matchWrap())
    }

    private fun placeRow(name: String, sp: SavedPlace?, active: Boolean, snap: Snapshot?, onClick: () -> Unit): LinearLayout {
        val r = row().apply { setPadding(0, dp(12), 0, dp(12)); setOnClickListener { onClick() } }
        r.addView(text(if (active) "●" else "○", 16f, if (active) GOLD else MUTED, REGULAR).apply { setPadding(0, 0, dp(12), 0) })
        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mid.addView(text(name, 15f, WHITE, if (active) MEDIUM else REGULAR))
        if (snap != null) mid.addView(text("${Fmt.d0(snap.airTemp)}° · vânt ${Fmt.d0(snap.windNow)} ${Fmt.dir(snap.windDirNow)} · " +
            "${snap.station ?: ""} ${snap.cota?.let { "$it cm" } ?: ""}", 12f, MUTED, LIGHT))
        r.addView(mid, LinearLayout.LayoutParams(0, -2, 1f))
        if (snap != null) r.addView(underlined(Fishing.label(snap.fishScore).lowercase(), Fishing.color(snap.fishScore), 12f, Gravity.END))
        return r
    }

    // =================== Acțiuni ===================

    /** Meniul de locații (atinge numele locului sus): alege, adaugă sau șterge. */
    private fun chooseLocation() {
        val list = Places.load(this)
        val active = if (gpsMode) null else Places.activeName(this)
        val items = (listOf("◉  Unde sunt acum (GPS)") +
            list.map { (if (it.name == active) "●  " else "○  ") + it.name } +
            listOf("≡  Localități de pe Dunăre…", "+  Salvează locul unde sunt", "+  Adaugă loc din Deltă…", "−  Șterge un loc salvat…")).toTypedArray()
        AlertDialog.Builder(this).setTitle("Alege locația")
            .setItems(items) { _, i ->
                when {
                    i == 0 -> useGpsNow()
                    i <= list.size -> { gpsMode = false; Places.setActive(this, list[i - 1].name); refresh() }
                    i == list.size + 1 -> pickDanube()
                    i == list.size + 2 -> {
                        if (!LocationHelper.hasPermission(this))
                            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)
                        else saveCurrent()
                    }
                    i == list.size + 3 -> pickPreset()
                    else -> deletePlace()
                }
            }.show()
    }

    private fun deletePlace() {
        val list = Places.load(this)
        if (list.isEmpty()) { toast("Nu ai locuri salvate"); return }
        AlertDialog.Builder(this).setTitle("Ce loc ștergi?")
            .setItems(list.map { it.name }.toTypedArray()) { _, i ->
                val n = list[i].name
                AlertDialog.Builder(this).setTitle("Ștergi $n?")
                    .setPositiveButton("Șterge") { _, _ -> Places.remove(this, n); toast("$n a fost șters"); refresh() }
                    .setNegativeButton("Renunță", null).show()
            }.show()
    }

    private fun useGpsNow() {
        if (!LocationHelper.hasPermission(this)) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)
            return
        }
        gpsMode = true; choosing = "Unde sunt acum"; tab = 0; refresh()
    }

    private fun saveCurrent() {
        if (!LocationHelper.hasPermission(this)) { toast("Permite accesul la locație"); return }
        toast("Caut locația GPS…")
        thread {
            val p = LocationHelper.best(this, true)
            val name = if (p.gps) LocationHelper.placeName(this, p.lat, p.lon) ?: "Loc ${Fmt.d1(p.lat)}, ${Fmt.d1(p.lon)}" else null
            runOnUiThread {
                if (name == null) toast("Nu am găsit locația GPS. Pornește locația telefonului.")
                else addPlace(SavedPlace(name, p.lat, p.lon))
            }
        }
    }

    /** Atingi numele locului (ex. Tulcea): lista localităților de pe Dunăre, derulată la locul ales.
     *  Alegerea aduce cota, vremea, presiunea și condițiile de pescuit de acolo și rămâne la redeschidere. */
    private fun pickDanube() {
        val cur = if (gpsMode) null else Places.activeName(this)
        val saved = Places.load(this).filter { sp -> Places.DANUBE.none { it.name == sp.name } }
        val places = Places.DANUBE + saved
        val items = (listOf("◉  Unde sunt acum (GPS)") + places.map { it.name } + listOf("⋯  Alte opțiuni (salvează / șterge locuri)")).toTypedArray()
        val sel = places.indexOfFirst { it.name == cur }.let { if (it >= 0) it + 1 else if (gpsMode) 0 else -1 }
        val dlg = AlertDialog.Builder(this).setTitle("Alege localitatea")
            .setSingleChoiceItems(items, sel) { d, i ->
                d.dismiss()
                when {
                    i == 0 -> useGpsNow()
                    i <= places.size -> { gpsMode = false; Places.setActive(this, places[i - 1].name); choosing = places[i - 1].name; tab = 0; refresh() }
                    else -> chooseLocation()
                }
            }
            .setNegativeButton("Renunță", null).create()
        dlg.setOnShowListener { if (sel > 0) dlg.listView?.setSelection((sel - 3).coerceAtLeast(0)) }
        dlg.show()
    }

    private fun pickPreset() {
        val items = Places.PRESETS.map { it.name }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Locuri din Deltă")
            .setItems(items) { _, i -> addPlace(Places.PRESETS[i]) }.show()
    }

    /** Un loc adăugat devine imediat locația principală. */
    private fun addPlace(p: SavedPlace) {
        val exists = Places.load(this).any { it.name == p.name }
        if (!exists && !Places.add(this, p)) { toast("Poți salva maximum ${Places.MAX} locații"); return }
        gpsMode = false
        Places.setActive(this, p.name)
        toast("${p.name} este acum locația principală")
        tab = 0
        refresh()
    }

    // =================== Componente ===================

    private fun card(title: String?, body: (LinearLayout) -> Unit) {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = glass(22)
        }
        if (title != null) c.addView(text(title.uppercase(), 13f, Theme.GOLD_LIGHT, MEDIUM).apply { letterSpacing = 0.07f }.apply { setPadding(0, 0, 0, dp(8)) })
        body(c)
        content.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
    }

    private fun kv(k: String, v: String, valueColor: Int = WHITE): LinearLayout {
        val r = row().apply { setPadding(0, dp(5), 0, dp(5)) }
        r.addView(text(k, 14f, MUTED, LIGHT), LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(text(v, 14f, valueColor, REGULAR).apply { gravity = Gravity.END })
        return r
    }

    /** Text cu o linie colorată dedesubt (verde / galben / roșu) — doar sublinierea e colorată. */
    private fun underlined(t: String, color: Int, size: Float, gravity: Int = Gravity.CENTER_HORIZONTAL): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; this.gravity = gravity }
        val tv = text(t, size, WHITE, REGULAR)
        val wrap = FrameLayout(this)
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        inner.addView(tv)
        inner.addView(View(this).apply { setBackgroundColor(color) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(if (size > 16) 3 else 2)).apply { topMargin = dp(2) })
        wrap.addView(inner, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(wrap)
        return box
    }

    private fun outlineButton(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t; textSize = 13f * TEXT_SCALE; setTextColor(WHITE); typeface = REGULAR; gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(Color.TRANSPARENT); cornerRadius = dp(23).toFloat(); setStroke(dp(1), GOLD) }
        setOnClickListener { onClick() }
    }

    /** Toate textele sunt mărite cu 20% pentru lizibilitate. */
    private fun text(t: String, size: Float, color: Int, tf: Typeface) = TextView(this).apply {
        text = t; textSize = size * TEXT_SCALE; setTextColor(color); typeface = tf
    }

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun dayLong(date: String): String {
        val d = runCatching { java.time.LocalDate.parse(date) }.getOrNull() ?: return date
        val names = listOf("Luni", "Marți", "Miercuri", "Joi", "Vineri", "Sâmbătă", "Duminică")
        return "${names[d.dayOfWeek.value - 1]} ${d.dayOfMonth}.${"%02d".format(d.monthValue)}"
    }
}
