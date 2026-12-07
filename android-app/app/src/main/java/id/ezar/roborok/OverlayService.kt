package id.ezar.roborok

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONException
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Floating overlay (game-booster style bubble) for RoboRok. Runs in the app
 * process as a foreground service and draws over other apps with
 * TYPE_APPLICATION_OVERLAY: a small draggable "R" icon that snaps to the
 * screen edge, expanding on tap into a compact bot control panel.
 *
 * This is app-process UI only — bot commands go through the Shizuku user
 * service (IRoborokService) via BotConnection, the process-wide connection
 * owner shared with MainActivity. The panel renders BotConnection's state
 * and can run the full connect sequence itself (HUBUNGKAN button), so it
 * works even if MainActivity was never opened in this session. The config
 * for Start comes from the persisted SharedPreferences via BotConfig, the
 * same helper MainActivity uses.
 */
class OverlayService : Service() {

    companion object {
        private const val CHANNEL_ID = "roborok_overlay"
        private const val NOTIF_ID = 1
        private const val IDLE_ALPHA = 0.75f

        @Volatile
        var running = false
            private set
    }

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: SharedPreferences
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var iconView: TextView
    private lateinit var iconParams: WindowManager.LayoutParams
    private var iconSizePx = 0

    private lateinit var panelView: LinearLayout
    private lateinit var panelParams: WindowManager.LayoutParams
    private var panelStatusDotBg: GradientDrawable? = null
    private lateinit var panelStatusView: TextView
    private lateinit var panelLogView: TextView
    private lateinit var panelLogScroll: ScrollView
    private lateinit var panelLogLp: LinearLayout.LayoutParams
    private lateinit var panelConnectRow: LinearLayout
    private lateinit var panelActionRow: LinearLayout
    private lateinit var panelConnectBtn: Button
    private lateinit var panelStartBtn: Button
    private lateinit var panelStopBtn: Button
    private var panelVisible = false
    private var viewsAttached = false

    private lateinit var botConnection: BotConnection

    // BotConnection notifies on the main thread; the panel just re-renders.
    private val connectionListener = BotConnection.Listener { refreshPanel() }

    private val logRefresher = object : Runnable {
        override fun run() {
            if (panelVisible) {
                refreshPanel()
                handler.postDelayed(this, 3000)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        prefs = getSharedPreferences(BotConfig.PREFS_NAME, MODE_PRIVATE)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        if (!startForegroundWithNotification()) {
            running = false
            stopSelf()
            return
        }
        // Build and attach exactly once per service instance. The panel
        // and icon are constructed a single time here; expanding and
        // collapsing the panel later only toggles its visibility, and
        // nothing ever re-adds views or children (a second addView of
        // the same view would throw anyway — the guards below make the
        // invariant structural rather than incidental).
        if (!::iconView.isInitialized) buildIcon()
        if (!::panelView.isInitialized) buildPanel()
        try {
            windowManager.addView(iconView, iconParams)
            windowManager.addView(panelView, panelParams)
            viewsAttached = true
        } catch (e: Exception) {
            // Overlay permission revoked while running, etc.
            stopSelf()
            return
        }
        botConnection = BotConnection.get(this)
        botConnection.addListener(connectionListener)
        refreshPanel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        START_STICKY

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(logRefresher)
        if (::botConnection.isInitialized) {
            // Only detach this panel as an observer. The binding itself is
            // shared process-wide and stays up for MainActivity.
            botConnection.removeListener(connectionListener)
        }
        if (viewsAttached) {
            try {
                if (::iconView.isInitialized) windowManager.removeView(iconView)
            } catch (_: Exception) {
            }
            try {
                if (::panelView.isInitialized) windowManager.removeView(panelView)
            } catch (_: Exception) {
            }
            viewsAttached = false
        }
        super.onDestroy()
    }

    // ---- Foreground notification ----

    private fun startForegroundWithNotification(): Boolean {
        return try {
            startForegroundWithNotificationInner()
        } catch (e: Exception) {
            // Missing FGS permission/type on some OEM builds, etc. The
            // service stops instead of crashing the app process.
            false
        }
    }

    private fun startForegroundWithNotificationInner(): Boolean {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "RoboRok Overlay", NotificationManager.IMPORTANCE_LOW)
        )

        val openApp = Intent(this, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val contentIntent = PendingIntent.getActivity(
            this, 0, openApp,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("RoboRok")
            .setContentText("Ikon mengambang aktif — ketuk ikon R untuk kontrol bot.")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
        return true
    }

    // ---- Views ----

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private fun buildIcon() {
        iconSizePx = dp(56)
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Ui.PRIMARY_CONTAINER)
            setStroke(dp(1), Ui.PRIMARY)
        }

        iconView = TextView(this).apply {
            text = "R"
            textSize = 24f
            typeface = Ui.headingFont(this@OverlayService)
            setTextColor(Ui.ON_PRIMARY_CONTAINER)
            gravity = Gravity.CENTER
            background = bg
            alpha = IDLE_ALPHA
        }

        val dm = resources.displayMetrics
        iconParams = WindowManager.LayoutParams(
            iconSizePx, iconSizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("overlay_x", dm.widthPixels - iconSizePx)
            y = prefs.getInt("overlay_y", dm.heightPixels / 3)
        }

        iconView.setOnTouchListener(IconTouchListener())
    }

    private fun buildPanel() {
        // Fully opaque card color. The panel used to be 0xF2 (95%)
        // translucent, which let the visually near-identical MainActivity
        // underneath (Mulai Bot / Stop pills, its Status line, its log
        // panel) bleed through at offset positions — the "ghosted,
        // duplicated" rendering in the owner's screen recording. An
        // opaque surface makes that class of artifact impossible.
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(Ui.CARD)
            setStroke(dp(1), Ui.OUTLINE_VAR)
        }

        panelView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = bg
            visibility = View.GONE
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "RoboRok"
            textSize = 16f
            typeface = Ui.headingFont(this@OverlayService)
            setTextColor(Ui.TEXT)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(Button(this).apply {
            text = "✕"
            textSize = 13f
            setTextColor(Ui.TEXT)
            isAllCaps = false
            background = Ui.circleBg(Ui.CARD_HIGHEST)
            setPadding(0, 0, 0, 0)
            minWidth = 0
            minimumWidth = 0
            setOnClickListener { setPanelVisible(false) }
        }, LinearLayout.LayoutParams(dp(30), dp(30)))
        panelView.addView(header)

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }
        panelStatusDotBg = Ui.circleBg(Ui.ERROR)
        statusRow.addView(View(this).apply {
            background = panelStatusDotBg
        }, LinearLayout.LayoutParams(dp(10), dp(10)))
        panelStatusView = TextView(this).apply {
            textSize = 13f
            typeface = Ui.bodyFont(this@OverlayService)
            setTextColor(Ui.TEXT_VAR)
            setBackgroundColor(Ui.CARD)
        }
        statusRow.addView(panelStatusView, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { leftMargin = dp(8) })
        panelView.addView(statusRow)

        // One action per row, full width: the old single row of four
        // weight-shared buttons squeezed "Buka Aplikasi" into ~92dp on
        // a 360dp screen, where its label wrapped and the row's height
        // lurched between states. Rows now swap as whole units per
        // connection state (see refreshPanel).
        panelConnectRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        panelConnectBtn = pillButton("HUBUNGKAN", Ui.PRIMARY, Ui.ON_PRIMARY).apply {
            setOnClickListener { connectFromPanel() }
        }
        panelConnectRow.addView(panelConnectBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT))
        panelView.addView(panelConnectRow)

        panelActionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        panelStartBtn = pillButton("Mulai", Ui.PRIMARY_CONTAINER, Ui.ON_PRIMARY_CONTAINER).apply {
            setOnClickListener { startBotFromPanel() }
        }
        panelActionRow.addView(panelStartBtn, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        panelStopBtn = pillButton("Stop", Ui.ERROR_CONTAINER, Ui.ON_ERROR_CONTAINER).apply {
            setOnClickListener { stopBotFromPanel() }
        }
        panelActionRow.addView(panelStopBtn, rowButtonLp())
        panelView.addView(panelActionRow)

        panelView.addView(pillButton("Buka Aplikasi", Ui.CARD_HIGHEST, Ui.TEXT).apply {
            setOnClickListener {
                startActivity(
                    Intent(this@OverlayService, MainActivity::class.java)
                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                setPanelVisible(false)
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        val logPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.insetBg(this@OverlayService)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        panelLogView = TextView(this).apply {
            textSize = 10f
            typeface = Ui.monoFont(this@OverlayService)
            setTextColor(Ui.TEXT_VAR)
            setBackgroundColor(Ui.BG)
        }
        panelLogScroll = ScrollView(this).apply { addView(panelLogView) }
        logPanel.addView(panelLogScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        // Height is state-driven in refreshPanel (compact while there
        // is no log to show, tall once the bot is running); 64dp is the
        // collapsed default so an empty box never dominates the panel.
        panelLogLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(64)
        ).apply { topMargin = dp(12) }
        panelView.addView(logPanel, panelLogLp)

        val panelWidth = minOf(dp(320), resources.displayMetrics.widthPixels - dp(24))
        panelParams = WindowManager.LayoutParams(
            panelWidth, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }
    }

    private fun rowButtonLp(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { leftMargin = dp(6) }

    private fun pillButton(text: String, fill: Int, textColor: Int): Button = Button(this).apply {
        this.text = text
        textSize = 12f
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
        Ui.stylePillButton(this@OverlayService, this, fill, textColor)
        setPadding(dp(8), dp(8), dp(8), dp(8))
        minWidth = 0
        minimumWidth = 0
    }

    // ---- Icon drag / tap ----

    private inner class IconTouchListener : View.OnTouchListener {
        private var downRawX = 0f
        private var downRawY = 0f
        private var startX = 0
        private var startY = 0
        private var moved = false

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = iconParams.x
                    startY = iconParams.y
                    moved = false
                    iconView.alpha = 1f
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).roundToInt()
                    val dy = (event.rawY - downRawY).roundToInt()
                    if (abs(dx) + abs(dy) > dp(8)) moved = true
                    if (moved) {
                        val dm = resources.displayMetrics
                        iconParams.x = (startX + dx).coerceIn(0, dm.widthPixels - iconSizePx)
                        iconParams.y = (startY + dy).coerceIn(0, dm.heightPixels - iconSizePx)
                        windowManager.updateViewLayout(iconView, iconParams)
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    iconView.alpha = IDLE_ALPHA
                    if (!moved) {
                        setPanelVisible(!panelVisible)
                    } else {
                        snapToEdge()
                        prefs.edit()
                            .putInt("overlay_x", iconParams.x)
                            .putInt("overlay_y", iconParams.y)
                            .apply()
                    }
                    return true
                }
            }
            return false
        }
    }

    private fun snapToEdge() {
        val dm = resources.displayMetrics
        val center = iconParams.x + iconSizePx / 2
        iconParams.x = if (center < dm.widthPixels / 2) 0 else dm.widthPixels - iconSizePx
        windowManager.updateViewLayout(iconView, iconParams)
    }

    private fun setPanelVisible(visible: Boolean) {
        panelVisible = visible
        if (visible) {
            // Place the panel next to the icon, kept on screen.
            val dm = resources.displayMetrics
            panelParams.x = iconParams.x.coerceIn(
                0, maxOf(0, dm.widthPixels - panelParams.width)
            )
            panelParams.y = (iconParams.y + iconSizePx + dp(6)).coerceIn(
                0, maxOf(0, dm.heightPixels - dp(320))
            )
            windowManager.updateViewLayout(panelView, panelParams)
            panelView.visibility = View.VISIBLE
            // Re-read the connection (and auto-bind when permission was
            // granted outside the app) before rendering, so the panel
            // never opens on a stale state.
            if (::botConnection.isInitialized) botConnection.refresh()
            refreshPanel()
            // The coarse clamp above guesses the panel height; correct
            // it with the measured height once laid out so the panel's
            // bottom edge can never run off the screen.
            panelView.post {
                val h = panelView.height
                if (h > 0 && panelVisible) {
                    val m = resources.displayMetrics
                    val maxY = maxOf(0, m.heightPixels - h - dp(8))
                    if (panelParams.y > maxY) {
                        panelParams.y = maxY
                        windowManager.updateViewLayout(panelView, panelParams)
                    }
                }
            }
            handler.removeCallbacks(logRefresher)
            handler.postDelayed(logRefresher, 3000)
        } else {
            panelView.visibility = View.GONE
            handler.removeCallbacks(logRefresher)
        }
    }

    // ---- Bot control via the shared BotConnection ----

    // Runs the same connect sequence as MainActivity's Hubungkan button:
    // binder check, Shizuku permission request (the dialog is hosted by
    // the Shizuku manager app, so it works from this service context),
    // then the user-service bind. Progress arrives via connectionListener.
    private fun connectFromPanel() {
        when (botConnection.connect()) {
            BotConnection.ConnectResult.READY ->
                panelStatusView.text = "Shizuku: terhubung."
            BotConnection.ConnectResult.NO_BINDER ->
                panelStatusView.text =
                    "Shizuku belum aktif — nyalakan Shizuku dulu, lalu tekan HUBUNGKAN lagi."
            BotConnection.ConnectResult.PERMISSION_REQUESTED ->
                panelStatusView.text =
                    "Menunggu izin Shizuku — setujui pada dialog yang muncul…"
            BotConnection.ConnectResult.CONNECTING ->
                panelStatusView.text = "Menghubungkan ke Shizuku…"
            BotConnection.ConnectResult.ERROR ->
                panelStatusView.text =
                    "Gagal menghubungi Shizuku: " + botConnection.lastErrorMessage
        }
    }

    private fun startBotFromPanel() {
        if (!botConnection.isReady()) {
            refreshPanel()
            return
        }
        // Required key depends on the vision provider, same as MainActivity.
        val provider = prefs.getString("vision_provider", "roboflow")
        if (provider == "gemini") {
            val geminiKey = prefs.getString("gemini_api_key", "")!!.trim()
            if (geminiKey.isEmpty()) {
                panelStatusView.text = "Isi Gemini API key di aplikasi dulu."
                return
            }
        } else {
            val key = prefs.getString("api_key", "")!!.trim()
            if (key.isEmpty() || key == "YOUR_API_KEY_HERE") {
                panelStatusView.text = "Isi Roboflow API key di aplikasi dulu."
                return
            }
        }
        try {
            when (botConnection.startBot(BotConfig.build(prefs))) {
                0 -> panelStatusView.text = "Bot dimulai."
                1 -> panelStatusView.text = "Bot sudah berjalan."
                else -> panelStatusView.text = "Gagal memulai bot — lihat log."
            }
        } catch (_: JSONException) {
            panelStatusView.text = "Gagal memulai bot — lihat log."
        }
        refreshPanel()
    }

    private fun stopBotFromPanel() {
        botConnection.stopBot()
        refreshPanel()
        panelStatusView.text = "Bot dihentikan."
    }

    private fun refreshPanel() {
        if (!::panelStatusView.isInitialized || !::botConnection.isInitialized) return
        val state = botConnection.state
        val ready = state == BotConnection.State.READY
        panelStatusDotBg?.setColor(
            when (state) {
                BotConnection.State.READY -> Ui.SUCCESS
                BotConnection.State.BINDER_NO_PERMISSION -> Ui.WARNING
                else -> Ui.ERROR
            }
        )
        // Whole rows swap per state: HUBUNGKAN (full width) while
        // unconnected, Mulai/Stop once READY. Buka Aplikasi is always
        // visible on its own row below them.
        panelConnectRow.visibility = if (ready) View.GONE else View.VISIBLE
        panelActionRow.visibility = if (ready) View.VISIBLE else View.GONE
        if (!ready) {
            setPanelLogHeight(false)
            panelStatusView.text = when (state) {
                BotConnection.State.NO_BINDER ->
                    "Shizuku: belum aktif — nyalakan Shizuku, lalu tekan HUBUNGKAN."
                BotConnection.State.BINDER_NO_PERMISSION -> when {
                    botConnection.isPermissionDenied ->
                        "Izin Shizuku ditolak — tekan HUBUNGKAN untuk mencoba lagi."
                    botConnection.isConnecting ->
                        "Menghubungkan ke Shizuku…"
                    botConnection.lastErrorMessage != null ->
                        "Gagal menghubungkan: " + botConnection.lastErrorMessage +
                            " — tekan HUBUNGKAN untuk mencoba lagi."
                    else ->
                        "Shizuku: aktif — tekan HUBUNGKAN untuk menyambung."
                }
                BotConnection.State.READY -> "" // unreachable, handled above
            }
            return
        }
        panelStatusView.text = if (botConnection.isRunning()) "Bot: berjalan" else "Bot: berhenti"
        val log = botConnection.tailLog(1500)
        setPanelLogHeight(!log.isNullOrBlank())
        if (log != null) {
            panelLogView.text = log
            panelLogScroll.post { panelLogScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    /** Compact log well (64dp) until there is log output worth showing. */
    private fun setPanelLogHeight(expanded: Boolean) {
        if (!::panelLogLp.isInitialized) return
        val target = dp(if (expanded) 150 else 64)
        if (panelLogLp.height != target) {
            panelLogLp.height = target
            if (::panelView.isInitialized) panelView.requestLayout()
        }
    }
}
