package id.ezar.roborok

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONException
import rikka.shizuku.Shizuku
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Floating overlay (game-booster style bubble) for RoboRok. Runs in the app
 * process as a foreground service and draws over other apps with
 * TYPE_APPLICATION_OVERLAY: a small draggable "R" icon that snaps to the
 * screen edge, expanding on tap into a compact bot control panel.
 *
 * This is app-process UI only — bot commands still go through the Shizuku
 * user service (IRoborokService), bound here independently so the panel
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
    private lateinit var panelStatusView: TextView
    private lateinit var panelLogView: TextView
    private lateinit var panelLogScroll: ScrollView
    private var panelVisible = false

    private var botService: IRoborokService? = null
    private var botArgs: Shizuku.UserServiceArgs? = null

    private val botConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            botService = IRoborokService.Stub.asInterface(binder)
            refreshPanel()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            botService = null
            refreshPanel()
        }
    }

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
        buildIcon()
        buildPanel()
        try {
            windowManager.addView(iconView, iconParams)
            windowManager.addView(panelView, panelParams)
        } catch (e: Exception) {
            // Overlay permission revoked while running, etc.
            stopSelf()
            return
        }
        connectBotService()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        START_STICKY

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(logRefresher)
        if (::iconView.isInitialized) windowManager.removeView(iconView)
        if (::panelView.isInitialized) windowManager.removeView(panelView)
        botArgs?.let { args ->
            try {
                Shizuku.unbindUserService(args, botConnection, true)
            } catch (_: Exception) {
            }
            botService = null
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
            setColor(0xFF3949AB.toInt())
            setStroke(dp(2), 0xFF9FA8DA.toInt())
        }

        iconView = TextView(this).apply {
            text = "R"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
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
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(0xE6212121.toInt())
        }

        panelView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(12))
            background = bg
            visibility = View.GONE
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "RoboRok"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(smallButton("✕").apply {
            setOnClickListener { setPanelVisible(false) }
        })
        panelView.addView(header)

        panelStatusView = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFFB0BEC5.toInt())
            setPadding(0, dp(4), 0, dp(6))
        }
        panelView.addView(panelStatusView)

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(smallButton("Mulai").apply {
            setOnClickListener { startBotFromPanel() }
        })
        btnRow.addView(smallButton("Stop").apply {
            setOnClickListener { stopBotFromPanel() }
        })
        btnRow.addView(smallButton("Buka Aplikasi").apply {
            setOnClickListener {
                startActivity(
                    Intent(this@OverlayService, MainActivity::class.java)
                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                setPanelVisible(false)
            }
        })
        panelView.addView(btnRow)

        panelLogView = TextView(this).apply {
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFFCFD8DC.toInt())
            setPadding(0, dp(6), 0, 0)
        }
        panelLogScroll = ScrollView(this).apply { addView(panelLogView) }
        panelView.addView(
            panelLogScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(150))
        )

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

    private fun smallButton(text: String): Button = Button(this).apply {
        this.text = text
        textSize = 12f
        setPadding(dp(6), 0, dp(6), 0)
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
            refreshPanel()
            handler.removeCallbacks(logRefresher)
            handler.postDelayed(logRefresher, 3000)
        } else {
            panelView.visibility = View.GONE
            handler.removeCallbacks(logRefresher)
        }
    }

    // ---- Bot control via the panel's own Shizuku binding ----

    private fun connectBotService() {
        if (botService != null) return
        // checkSelfPermission/bindUserService throw IllegalStateException
        // when the Shizuku binder is not (or no longer) received; with
        // Shizuku stopped the panel simply stays unconnected.
        try {
            if (!Shizuku.pingBinder()) return
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return
            botArgs = Shizuku.UserServiceArgs(
                ComponentName(packageName, RoborokService::class.java.name)
            ).daemon(false).processNameSuffix("bot").debuggable(false).version(1)
            Shizuku.bindUserService(botArgs!!, botConnection)
        } catch (_: Throwable) {
            // Throwable, not Exception: a missing Shizuku library class
            // surfaces as NoClassDefFoundError (an Error) on first touch.
        }
    }

    private fun startBotFromPanel() {
        if (botService == null) {
            connectBotService()
            if (botService == null) {
                panelStatusView.text =
                    "Shizuku belum terhubung — buka aplikasi RoboRok dan hubungkan Shizuku dulu."
                return
            }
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
        val binaryPath = applicationInfo.nativeLibraryDir + "/libroborok.so"
        try {
            when (botService!!.startBot(BotConfig.build(prefs), binaryPath)) {
                0 -> panelStatusView.text = "Bot dimulai."
                1 -> panelStatusView.text = "Bot sudah berjalan."
                else -> panelStatusView.text = "Gagal memulai bot — lihat log."
            }
        } catch (e: RemoteException) {
            panelStatusView.text = "Gagal memulai bot — lihat log."
        } catch (e: JSONException) {
            panelStatusView.text = "Gagal memulai bot — lihat log."
        }
        refreshPanel()
    }

    private fun stopBotFromPanel() {
        botService?.let {
            try {
                it.stopBot()
                panelStatusView.text = "Bot dihentikan."
            } catch (_: RemoteException) {
            }
        }
        refreshPanel()
    }

    private fun refreshPanel() {
        if (!::panelStatusView.isInitialized) return
        val svc = botService
        if (svc == null) {
            panelStatusView.text =
                "Shizuku: belum terhubung (buka aplikasi untuk menghubungkan)."
        } else {
            try {
                panelStatusView.text = if (svc.isRunning) "Bot: berjalan" else "Bot: berhenti"
            } catch (e: RemoteException) {
                panelStatusView.text = "Shizuku: terputus"
            }
            try {
                panelLogView.text = svc.tailLog(1500)
                panelLogScroll.post { panelLogScroll.fullScroll(View.FOCUS_DOWN) }
            } catch (_: Exception) {
            }
        }
    }
}
