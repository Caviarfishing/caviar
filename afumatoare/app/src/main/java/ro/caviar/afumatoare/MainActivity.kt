package ro.caviar.afumatoare

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var root: LinearLayout

    // culori
    private val brown = Color.parseColor("#4E342E")
    private val orange = Color.parseColor("#E65100")
    private val cardBg = Color.parseColor("#FFF8F1")
    private val green = Color.parseColor("#2E7D32")
    private val red = Color.parseColor("#C62828")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.parseColor("#EFEBE9"))
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(18), dp(14), dp(30))
        }
        scroll.addView(root)
        setContentView(scroll)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        val p = Prefs.p(this)
        if (p.getBoolean(Prefs.RUNNING, false)) {
            SmokeService.resume(this) // se asigură că programul rulează (ex. după repornirea telefonului)
        } else if (DeviceProgram.hasBackup(this) && Prefs.deviceId(this).isNotEmpty()) {
            Thread { DeviceProgram.restore(this, Ewelink(this), Prefs.deviceId(this)) }.start()
        }
        render()
        ui.post(refresher)
    }

    override fun onPause() {
        ui.removeCallbacks(refresher)
        super.onPause()
    }

    private val refresher = object : Runnable {
        override fun run() {
            if (Prefs.p(this@MainActivity).getBoolean(Prefs.RUNNING, false)) render()
            ui.postDelayed(this, 5000)
        }
    }

    // ================================================================== ecran

    private fun render() {
        root.removeAllViews()
        root.addView(header("🔥 Afumătoare"))

        val p = Prefs.p(this)
        if (p.getBoolean(Prefs.RUNNING, false)) {
            renderRunning()
        } else {
            p.getString(Prefs.FINISHED_MSG, null)?.let { msg ->
                root.addView(card().apply {
                    addView(label(msg, 15f, brown))
                    addView(smallButton("Am văzut") {
                        p.edit().remove(Prefs.FINISHED_MSG).apply(); render()
                    })
                })
            }
        }

        renderAccount()
        if (Prefs.isLoggedIn(this)) renderDevice()
        if (!p.getBoolean(Prefs.RUNNING, false)) renderModes()
        renderBattery()
    }

    private fun renderRunning() {
        val p = Prefs.p(this)
        val mode = Modes.running(this) ?: return
        val idx = p.getInt(Prefs.STAGE, 0).coerceAtMost(mode.stages.size - 1)
        val s = mode.stages[idx]
        val stageLeft = s.minutes * 60_000L - (System.currentTimeMillis() - p.getLong(Prefs.STAGE_START, 0))
        val totalLeft = stageLeft + mode.stages.drop(idx + 1).sumOf { it.minutes } * 60_000L
        val temp = p.getString(Prefs.LAST_TEMP, "")
        val sw = p.getString(Prefs.LAST_SWITCH, "")
        val upd = p.getLong(Prefs.LAST_UPDATE, 0)
        val ago = if (upd == 0L) "încă nu" else "acum ${((System.currentTimeMillis() - upd) / 1000)} s"

        root.addView(card(Color.parseColor("#FFE0B2")).apply {
            addView(label("ÎN CURS: ${mode.name}", 20f, orange, bold = true))
            addView(label("Etapa ${idx + 1}/${mode.stages.size}: ${s.name}  (${fmt(s.min)}–${fmt(s.max)}°C)", 17f, brown, bold = true))
            addView(label(if (temp.isNullOrEmpty()) "Temperatura: ?" else "Temperatura: $temp°C", 30f, brown, bold = true))
            addView(label(when (sw) { "on" -> "Rezistența: PORNITĂ"; "off" -> "Rezistența: oprită"; else -> "Rezistența: ?" },
                16f, if (sw == "on") red else green, bold = true))
            addView(label("Etapa se termină în ${durationText((stageLeft / 60_000L).toInt().coerceAtLeast(0))} · " +
                "total rămas ${durationText((totalLeft / 60_000L).toInt().coerceAtLeast(0))}", 14f, brown))
            addView(label("Ultima citire: $ago · ${p.getString(Prefs.LAST_MESSAGE, "")}", 12f, Color.DKGRAY))
            if (idx == mode.stages.size - 1 && mode.coreTemp > 0) {
                addView(label("La final verifică cu sonda: ${mode.coreTemp}°C în miez.", 14f, red, bold = true))
            }
            addView(row(
                button("Etapa următoare", brown) {
                    confirm("Treci la etapa următoare acum?") { SmokeService.next(this@MainActivity); later() }
                },
                button("OPREȘTE", red) {
                    confirm("Oprești programul? Rezistența se oprește.") { SmokeService.stop(this@MainActivity); later() }
                }
            ))
        })
    }

    private fun renderAccount() {
        val c = card()
        if (Prefs.isLoggedIn(this)) {
            c.addView(label("eWeLink: conectat (regiunea ${Prefs.region(this)})", 14f, green, bold = true))
            c.addView(smallButton("Deconectează") {
                confirm("Te deconectezi de la eWeLink?") { Prefs.logout(this); render() }
            })
        } else {
            c.addView(label("1. Conectare eWeLink", 18f, brown, bold = true))
            c.addView(label("Din dev.ewelink.cc (aplicația ta) copiază App ID și App Secret. " +
                "Adresa de redirect de mai jos trebuie să fie identică cu cea pusă acolo.", 13f, Color.DKGRAY))
            val appId = input("App ID", Prefs.appId(this))
            val secret = input("App Secret", Prefs.appSecret(this), password = true)
            val redirect = input("Redirect URL", Prefs.redirectUrl(this))
            c.addView(appId); c.addView(secret); c.addView(redirect)
            c.addView(button("Conectează-te la eWeLink", orange) {
                if (appId.text.isBlank() || secret.text.isBlank() || redirect.text.isBlank()) {
                    toast("Completează toate cele 3 câmpuri"); return@button
                }
                Prefs.p(this).edit()
                    .putString("appId", appId.text.toString().trim())
                    .putString("appSecret", secret.text.toString().trim())
                    .putString("redirectUrl", redirect.text.toString().trim())
                    .apply()
                startActivity(Intent(this, LoginActivity::class.java))
            })
        }
        root.addView(c)
    }

    private fun renderDevice() {
        val c = card()
        val name = Prefs.deviceName(this)
        c.addView(label("Afumătoarea (Sonoff)", 18f, brown, bold = true))
        c.addView(label(if (name.isEmpty()) "Nu ai ales dispozitivul." else name, 16f, if (name.isEmpty()) red else brown))
        val tempView = label("", 22f, brown, bold = true)
        c.addView(tempView)
        c.addView(row(
            button("Alege dispozitivul", brown) { pickDevice() },
            button("Citește acum", brown) { readNow(tempView) }
        ))
        root.addView(c)
        if (name.isNotEmpty() && !Prefs.p(this).getBoolean(Prefs.RUNNING, false)) readNow(tempView)
    }

    private fun renderModes() {
        root.addView(label("Moduri de afumare", 18f, brown, bold = true).apply { setPadding(dp(4), dp(14), 0, dp(4)) })
        root.addView(label("Apasă Pornește: programul începe acum, indiferent de oră.", 13f, Color.DKGRAY).apply { setPadding(dp(4), 0, 0, dp(6)) })
        for (m in Modes.load(this)) {
            root.addView(card().apply {
                addView(label(m.name, 20f, orange, bold = true))
                addView(label(m.summary(), 13f, brown))
                addView(row(
                    button("▶ Pornește", green) { startMode(m) },
                    button("Modifică", brown) { editMode(m) }
                ))
            })
        }
        root.addView(smallButton("Revino la programele inițiale") {
            confirm("Ștergi modificările și revii la programele inițiale?") {
                Modes.save(this, Modes.defaults()); render()
            }
        })
    }

    private fun renderBattery() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) return
        root.addView(card(Color.parseColor("#FFEBEE")).apply {
            addView(label("Ca programul să meargă cu ecranul stins, permite aplicației să ruleze în fundal.", 13f, red))
            addView(smallButton("Permite rularea în fundal") { askBattery() })
        })
    }

    // ================================================================== acțiuni

    private fun startMode(m: Mode) {
        if (!Prefs.isLoggedIn(this)) { toast("Conectează-te întâi la eWeLink"); return }
        if (Prefs.deviceId(this).isEmpty()) { toast("Alege întâi dispozitivul"); return }
        val kinds = arrayOf(Modes.VAR_COOKED, Modes.VAR_SMOKED, Modes.VAR_COLD)
        val labels = arrayOf(
            "Afumat și gătit  (${durationText(m.totalMinutes)})",
            "Doar afumat, fără gătire  (${durationText(m.stages.dropLast(1).sumOf { it.minutes })})",
            "Crud-uscat – afumare la rece (18–25°C)"
        )
        AlertDialog.Builder(this)
            .setTitle("${m.name}: cum îl vrei?")
            .setItems(labels) { _, i ->
                if (kinds[i] == Modes.VAR_COLD) askColdHours(m) else confirmStart(Modes.variant(m, kinds[i]))
            }
            .setNegativeButton("Renunță", null)
            .show()
    }

    private fun askColdHours(m: Mode) {
        val hours = input("Ore de afumare la rece", "8", number = true)
        AlertDialog.Builder(this)
            .setTitle("Crud-uscat: câte ore azi?")
            .setMessage("Rezistența ține doar 18–25°C (să nu înghețe / să nu se încălzească). Fumul îl dai tu, la rece.")
            .setView(LinearLayout(this).apply { setPadding(dp(20), 0, dp(20), 0); addView(hours) })
            .setPositiveButton("Mai departe") { _, _ ->
                val h = hours.text.toString().replace(',', '.').toDoubleOrNull()?.toInt()?.coerceIn(1, 72) ?: 8
                confirmStart(Modes.variant(m, Modes.VAR_COLD, h))
            }
            .setNegativeButton("Renunță", null)
            .show()
    }

    private fun confirmStart(program: Mode) {
        AlertDialog.Builder(this)
            .setTitle("Pornești „${program.name}”?")
            .setMessage(program.summary() + "\n\nProgramul se scrie și în Sonoff (regulile Auto), deci merge mai departe chiar dacă telefonul se închide sau pierde internetul; la final Sonoff oprește singur rezistența. Regulile tale Auto se pun la loc la final.\n\nÎnainte: dezactivează scenele eWeLink ale afumătorii, altfel se bat cu programul.")
            .setPositiveButton("Pornește acum") { _, _ ->
                if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) askBattery()
                SmokeService.start(this, program)
                later()
            }
            .setNegativeButton("Renunță", null)
            .show()
    }

    private fun pickDevice() {
        toast("Caut dispozitivele…")
        Thread {
            try {
                val list = Ewelink(this).listDevices()
                runOnUiThread {
                    if (list.isEmpty()) { toast("Nu am găsit dispozitive"); return@runOnUiThread }
                    val names = list.map { d ->
                        d.name + (d.temp?.let { "  ·  ${fmt(it)}°C" } ?: "") + if (!d.online) "  (offline)" else ""
                    }.toTypedArray()
                    AlertDialog.Builder(this)
                        .setTitle("Alege afumătoarea")
                        .setItems(names) { _, i ->
                            Prefs.p(this).edit()
                                .putString("deviceId", list[i].id)
                                .putString("deviceName", list[i].name)
                                .apply()
                            render()
                        }
                        .show()
                }
            } catch (e: Exception) {
                runOnUiThread { showError("Nu am putut citi dispozitivele:\n${e.message}") }
            }
        }.start()
    }

    private fun readNow(target: TextView) {
        val id = Prefs.deviceId(this)
        if (id.isEmpty()) return
        target.text = "Citesc…"
        Thread {
            try {
                val st = Ewelink(this).status(id)
                runOnUiThread {
                    target.text = (st.temp?.let { "${fmt(Math.round(it * 10) / 10.0)}°C" } ?: "Temperatură indisponibilă") +
                        when (st.switchOn) { true -> " · rezistența PORNITĂ"; false -> " · rezistența oprită"; null -> "" }
                }
            } catch (e: Exception) {
                runOnUiThread { target.text = "Eroare: ${e.message}" }
            }
        }.start()
    }

    private fun editMode(m: Mode) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        val nameIn = input("Nume mod", m.name)
        val coreIn = input("Temperatura din miez (°C)", m.coreTemp.toString(), number = true)
        box.addView(nameIn); box.addView(coreIn)
        val fields = m.stages.map { s ->
            box.addView(label(s.name, 15f, orange, bold = true).apply { setPadding(0, dp(10), 0, 0) })
            val n = input("Nume etapă", s.name)
            val lo = input("Minim °C (pornește sub)", fmt(s.min), number = true)
            val hi = input("Maxim °C (oprește peste)", fmt(s.max), number = true)
            val mi = input("Durată (minute)", s.minutes.toString(), number = true)
            box.addView(n); box.addView(row(lo, hi)); box.addView(mi)
            listOf(n, lo, hi, mi)
        }
        AlertDialog.Builder(this)
            .setTitle("Modifică „${m.name}”")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Salvează") { _, _ ->
                try {
                    val newStages = fields.map { f ->
                        val lo = f[1].text.toString().replace(',', '.').toDouble()
                        val hi = f[2].text.toString().replace(',', '.').toDouble()
                        val min = f[3].text.toString().toInt()
                        require(hi > lo) { "Maximul trebuie să fie mai mare decât minimul" }
                        require(min > 0) { "Durata trebuie să fie peste 0" }
                        require(hi <= 150) { "Maxim 150°C" }
                        Stage(f[0].text.toString().ifBlank { "Etapă" }, lo, hi, min)
                    }
                    val all = Modes.load(this)
                    val i = all.indexOfFirst { it.id == m.id }
                    if (i >= 0) {
                        all[i] = Mode(m.id, nameIn.text.toString().ifBlank { m.name },
                            coreIn.text.toString().toIntOrNull() ?: m.coreTemp, newStages.toMutableList())
                        Modes.save(this, all)
                    }
                    render()
                } catch (e: Exception) {
                    showError("Valori greșite: ${e.message}")
                }
            }
            .setNegativeButton("Renunță", null)
            .show()
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    // ================================================================== ajutoare UI

    private fun later() = ui.postDelayed({ render() }, 1500)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun header(t: String) = TextView(this).apply {
        text = t; textSize = 28f; setTextColor(brown); typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(4), 0, 0, dp(10))
    }

    private fun label(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(3), 0, dp(3))
    }

    private fun card(bg: Int = cardBg) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = GradientDrawable().apply { setColor(bg); cornerRadius = dp(14).toFloat() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(12) }
    }

    private fun button(t: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 16f; setTextColor(Color.WHITE)
        background = GradientDrawable().apply { setColor(color); cornerRadius = dp(10).toFloat() }
        minHeight = dp(52)
        setOnClickListener { onClick() }
    }

    private fun smallButton(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 13f
        setOnClickListener { onClick() }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(8), 0, 0)
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) marginStart = dp(8)
            })
        }
    }

    private fun input(hint: String, value: String, password: Boolean = false, number: Boolean = false) = EditText(this).apply {
        this.hint = hint
        setText(value)
        isSingleLine = true
        inputType = when {
            password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            number -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
    }

    private fun confirm(msg: String, yes: () -> Unit) {
        AlertDialog.Builder(this).setMessage(msg)
            .setPositiveButton("Da") { _, _ -> yes() }
            .setNegativeButton("Nu", null).show()
    }

    private fun showError(msg: String) {
        AlertDialog.Builder(this).setTitle("Atenție").setMessage(msg).setPositiveButton("OK", null).show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
