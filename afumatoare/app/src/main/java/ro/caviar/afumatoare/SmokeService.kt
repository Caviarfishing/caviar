package ro.caviar.afumatoare

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager

/**
 * Serviciul care ține programul de afumare: la fiecare 30 de secunde citește temperatura
 * din Sonoff (prin eWeLink) și pornește / oprește releul după limitele etapei curente.
 * Etapele se numără de la momentul în care apeși Start, indiferent de oră.
 */
class SmokeService : Service() {

    companion object {
        const val ACTION_START = "start"
        const val ACTION_NEXT = "next"
        const val ACTION_STOP = "stop"
        const val EXTRA_PROGRAM = "program"

        private const val CH_STATUS = "status"
        private const val CH_ALERT = "alerte"
        private const val NOTIF_ID = 1
        private const val TICK_MS = 30_000L
        private const val NO_DATA_LIMIT_MS = 5 * 60_000L   // fără temperatură 5 min -> oprește rezistența
        private const val OVERHEAT_MARGIN = 10.0           // peste max + 10°C -> alarmă

        fun start(ctx: Context, program: Mode) = send(ctx, ACTION_START, program.toJson().toString())
        fun next(ctx: Context) = send(ctx, ACTION_NEXT, null)
        fun stop(ctx: Context) = send(ctx, ACTION_STOP, null)
        fun resume(ctx: Context) = send(ctx, "resume", null)

        private fun send(ctx: Context, action: String, programJson: String?) {
            val i = Intent(ctx, SmokeService::class.java).setAction(action)
            if (programJson != null) i.putExtra(EXTRA_PROGRAM, programJson)
            ctx.startForegroundService(i)
        }
    }

    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private lateinit var api: Ewelink
    private var wakeLock: PowerManager.WakeLock? = null

    private var lastGoodData = 0L
    private var overheatAlerted = -1
    private var noDataAlerted = false

    private val prefs get() = Prefs.p(this)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        api = Ewelink(this)
        createChannels()
        thread = HandlerThread("afumare").apply { start() }
        handler = Handler(thread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat(buildStatus("Pornesc…"))
        when (intent?.action) {
            ACTION_START -> {
                val program = intent.getStringExtra(EXTRA_PROGRAM) ?: return START_NOT_STICKY
                val now = System.currentTimeMillis()
                prefs.edit()
                    .putBoolean(Prefs.RUNNING, true)
                    .putString(Prefs.RUN_PROGRAM, program)
                    .putInt(Prefs.STAGE, 0)
                    .putLong(Prefs.STAGE_START, now)
                    .putLong(Prefs.PROGRAM_START, now)
                    .putString(Prefs.LAST_MESSAGE, "Program pornit")
                    .remove(Prefs.FINISHED_MSG)
                    .apply()
                overheatAlerted = -1
                noDataAlerted = false
                lastGoodData = now
                beginLoop()
                handler.post { writeDeviceRules() }
            }
            ACTION_NEXT -> handler.post {
                if (prefs.getBoolean(Prefs.RUNNING, false)) {
                    advanceStage("Ai trecut manual la etapa următoare")
                    writeDeviceRules()
                    tickNow()
                }
            }
            ACTION_STOP -> handler.post { finish("Program oprit de tine. Rezistența a fost oprită.") }
            else -> {
                // repornit de sistem: continuă dacă un program era în curs
                if (prefs.getBoolean(Prefs.RUNNING, false)) {
                    lastGoodData = System.currentTimeMillis()
                    beginLoop()
                } else {
                    stopSelf()
                }
            }
        }
        return START_STICKY
    }

    private fun beginLoop() {
        acquireWakeLock()
        handler.removeCallbacksAndMessages(null)
        handler.post(loop)
    }

    private val loop = object : Runnable {
        override fun run() {
            tickNow()
            if (prefs.getBoolean(Prefs.RUNNING, false)) handler.postDelayed(this, TICK_MS)
        }
    }

    // ------------------------------------------------------------------ logica

    private fun tickNow() {
        if (!prefs.getBoolean(Prefs.RUNNING, false)) return
        val mode = Modes.running(this)
        val deviceId = Prefs.deviceId(this)
        if (mode == null || deviceId.isEmpty()) {
            finish("Lipsește modul sau dispozitivul. Program oprit.")
            return
        }

        // etapa curentă (după timpul scurs de la începutul ei)
        var idx = prefs.getInt(Prefs.STAGE, 0)
        val stageStart = prefs.getLong(Prefs.STAGE_START, System.currentTimeMillis())
        if (idx < mode.stages.size &&
            System.currentTimeMillis() - stageStart >= mode.stages[idx].minutes * 60_000L) {
            advanceStage(null)
            idx = prefs.getInt(Prefs.STAGE, 0)
        }
        if (!prefs.getBoolean(Prefs.RUNNING, false)) return
        if (idx >= mode.stages.size) {
            finish("Program „${mode.name}” terminat." + if (mode.coreTemp > 0) " Verifică ${mode.coreTemp}°C în miez." else "")
            return
        }
        val stage = mode.stages[idx]

        try {
            val st = api.status(deviceId)
            val temp = st.temp
            var switchOn = st.switchOn
            var msg: String

            if (temp == null) {
                msg = "Senzorul nu trimite temperatura"
                checkNoData(deviceId)
            } else {
                lastGoodData = System.currentTimeMillis()
                noDataAlerted = false
                val want: Boolean? = when {
                    temp >= stage.max + OVERHEAT_MARGIN -> {
                        if (overheatAlerted != idx) {
                            alert("Temperatură prea mare!", "${fmt(temp)}°C în afumătoare (limita ${fmt(stage.max)}°C). Am oprit rezistența – verifică focul / rumegușul.")
                            overheatAlerted = idx
                        }
                        false
                    }
                    temp < stage.min -> true
                    temp > stage.max -> false
                    else -> null // între limite: lasă cum e
                }
                if (want != null && want != switchOn) {
                    Thread.sleep(700) // eWeLink cere minim 500 ms între apeluri
                    api.setSwitch(deviceId, want)
                    switchOn = want
                }
                msg = "OK"
            }

            prefs.edit()
                .putString(Prefs.LAST_TEMP, temp?.let { fmt(Math.round(it * 10) / 10.0) } ?: "")
                .putString(Prefs.LAST_SWITCH, when (switchOn) { true -> "on"; false -> "off"; null -> "" })
                .putLong(Prefs.LAST_UPDATE, System.currentTimeMillis())
                .putString(Prefs.LAST_MESSAGE, msg)
                .apply()
        } catch (e: Exception) {
            prefs.edit().putString(Prefs.LAST_MESSAGE, "Eroare legătură: ${e.message}").apply()
            checkNoData(deviceId)
        }
        updateNotification(mode, idx)
    }

    /** Dacă de 5 minute nu avem temperatură, oprim rezistența (siguranță) și anunțăm. */
    private fun checkNoData(deviceId: String) {
        if (System.currentTimeMillis() - lastGoodData < NO_DATA_LIMIT_MS || noDataAlerted) return
        noDataAlerted = true
        if (DeviceProgram.rulesActive(this)) {
            alert("Nu am legătură cu afumătoarea", "De 5 minute nu primesc date. Programul e scris în Sonoff și continuă singur; la final Sonoff oprește rezistența.")
        } else {
            try { api.setSwitch(deviceId, false) } catch (_: Exception) { }
            alert("Nu mai primesc temperatura", "De 5 minute nu am date de la afumătoare. Am încercat să opresc rezistența. Verifică internetul și senzorul.")
        }
    }

    /** Scrie etapele rămase în Sonoff, ca programul să continue și fără telefon. */
    private fun writeDeviceRules() {
        val mode = Modes.running(this) ?: return
        val deviceId = Prefs.deviceId(this)
        if (deviceId.isEmpty()) return
        try { Thread.sleep(800) } catch (_: Exception) { } // pauză între apeluri eWeLink
        val ok = DeviceProgram.write(this, api, deviceId, mode,
            prefs.getInt(Prefs.STAGE, 0), prefs.getLong(Prefs.STAGE_START, System.currentTimeMillis()))
        if (!ok) alert("Programul NU e salvat în Sonoff",
            "Nu am putut scrie regulile în afumătoare. Aplicația controlează în continuare, dar ține telefonul pornit și conectat.")
    }

    private fun advanceStage(reason: String?) {
        val mode = Modes.running(this) ?: return
        val idx = prefs.getInt(Prefs.STAGE, 0) + 1
        prefs.edit().putInt(Prefs.STAGE, idx).putLong(Prefs.STAGE_START, System.currentTimeMillis()).apply()
        if (idx < mode.stages.size) {
            val s = mode.stages[idx]
            val extra = if (idx == mode.stages.size - 1 && mode.coreTemp > 0) " La final verifică ${mode.coreTemp}°C în miez." else ""
            alert("${mode.name}: ${s.name}", (reason?.let { "$it. " } ?: "") +
                "Etapa ${idx + 1}/${mode.stages.size}: ${fmt(s.min)}–${fmt(s.max)}°C, ${durationText(s.minutes)}.$extra")
        }
    }

    private fun finish(message: String) {
        val deviceId = Prefs.deviceId(this)
        var off = false
        if (deviceId.isNotEmpty()) {
            for (i in 0 until 3) {
                try { api.setSwitch(deviceId, false); off = true; break } catch (_: Exception) { Thread.sleep(2000) }
            }
        }
        var text = if (off || deviceId.isEmpty()) message else "$message ATENȚIE: nu am reușit să opresc releul – oprește-l din eWeLink!"
        if (deviceId.isNotEmpty() && DeviceProgram.hasBackup(this)) {
            try { Thread.sleep(700) } catch (_: Exception) { }
            if (!DeviceProgram.restore(this, api, deviceId)) {
                text += " Regulile tale Auto vechi le pun la loc data viitoare când deschizi aplicația."
            }
        }
        prefs.edit()
            .putBoolean(Prefs.RUNNING, false)
            .putString(Prefs.FINISHED_MSG, text)
            .putString(Prefs.LAST_MESSAGE, text)
            .putString(Prefs.LAST_SWITCH, if (off) "off" else prefs.getString(Prefs.LAST_SWITCH, ""))
            .apply()
        alert("Afumare terminată", text)
        handler.removeCallbacksAndMessages(null)
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        thread.quitSafely()
        releaseWakeLock()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ notificări

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_STATUS, "Program în curs", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Alerte afumare", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildStatus(text: String, title: String = "Afumătoare"): Notification =
        Notification.Builder(this, CH_STATUS)
            .setSmallIcon(R.drawable.ic_afumatoare)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .build()

    private fun updateNotification(mode: Mode, idx: Int) {
        if (!prefs.getBoolean(Prefs.RUNNING, false) || idx >= mode.stages.size) return
        val s = mode.stages[idx]
        val left = s.minutes * 60_000L - (System.currentTimeMillis() - prefs.getLong(Prefs.STAGE_START, 0))
        val temp = prefs.getString(Prefs.LAST_TEMP, "")
        val sw = when (prefs.getString(Prefs.LAST_SWITCH, "")) { "on" -> "rezistența PORNITĂ"; "off" -> "rezistența oprită"; else -> "" }
        val text = "${s.name} ${idx + 1}/${mode.stages.size} · ${fmt(s.min)}–${fmt(s.max)}°C · " +
            "acum ${if (temp.isNullOrEmpty()) "?" else "$temp°C"} · $sw · mai sunt ${durationText((left / 60_000L).toInt().coerceAtLeast(0))}"
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildStatus(text, mode.name))
    }

    private fun alert(title: String, text: String) {
        val n = Notification.Builder(this, CH_ALERT)
            .setSmallIcon(R.drawable.ic_afumatoare)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
        getSystemService(NotificationManager::class.java).notify((System.currentTimeMillis() % 100000).toInt() + 10, n)
    }

    private fun startForegroundCompat(n: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "afumatoare:program").apply {
            setReferenceCounted(false)
            acquire(24 * 3600_000L)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }
}
