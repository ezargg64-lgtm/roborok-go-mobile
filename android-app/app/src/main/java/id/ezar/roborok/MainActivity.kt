package id.ezar.roborok

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import org.json.JSONException
import org.json.JSONObject

class MainActivity : Activity() {

    // Per-instance feature flags from the Go core's InstanceConfig
    // (internal/utils/config.go), in display order: config key, label, default.
    private data class Feature(val key: String, val label: String, val default: Boolean)

    companion object {
        private const val PREFS_NAME = "roborok_prefs"
        private val GATHER_TYPES = arrayOf("any", "food", "wood", "stone", "gold")

        // Vision providers from the Go core's GlobalConfig (vision_provider):
        // display labels next to the config values they map to.
        private val PROVIDER_VALUES = arrayOf("roboflow", "gemini", "hybrid")
        private val PROVIDER_LABELS = arrayOf(
            "Roboflow", "Gemini (AI)", "Hybrid (Roboflow + Gemini)"
        )
        private val FEATURES = listOf(
            Feature("claim_quests", "Klaim quest", true),
            Feature("claim_only_main_quest", "Hanya quest utama", false),
            Feature("enable_scout_micromanagement", "Manajemen scout", true),
            Feature("collect_resources", "Kumpulkan resource kota", true),
            Feature("gather_resources", "Gathering di map", true),
            Feature("farm_barbarians", "Farm barbarian", true),
            Feature("produce_materials", "Produksi material (blacksmith)", true),
            Feature("buy_mystery_merchant", "Mystery merchant", true),
            Feature("enable_captcha_guard", "Penjaga captcha (jeda otomatis)", true)
        )
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var providerSpinner: Spinner
    private lateinit var apiKeyInput: EditText
    private lateinit var geminiKeyInput: EditText
    private lateinit var civInput: EditText
    private lateinit var barbLevelInput: EditText
    private lateinit var gatherTypeSpinner: Spinner
    private val featureSwitches = LinkedHashMap<String, Switch>()
    private lateinit var shizukuStatusView: TextView
    private lateinit var overlayStatusView: TextView
    private lateinit var overlaySwitch: Switch
    private lateinit var statusView: TextView
    private lateinit var logView: TextView
    private lateinit var botConnection: BotConnection
    private val handler = Handler(Looper.getMainLooper())

    // BotConnection owns the binder, the permission flow and the single
    // user-service binding; this screen only renders its state. The
    // overlay panel renders the same state, so the two can never diverge.
    private val connectionListener = BotConnection.Listener { state ->
        renderConnectionState()
        if (state == BotConnection.State.READY) {
            setStatus("Terhubung ke proses Shizuku. Siap jalan.")
            refreshLog()
        } else if (state == BotConnection.State.BINDER_NO_PERMISSION &&
            botConnection.isPermissionDenied
        ) {
            setStatus("Izin Shizuku ditolak.")
        }
    }

    private fun renderConnectionState() {
        when (botConnection.state) {
            BotConnection.State.READY ->
                shizukuStatusView.text = "Shizuku: terhubung"
            BotConnection.State.NO_BINDER ->
                shizukuStatusView.text = "Shizuku: belum aktif"
            BotConnection.State.BINDER_NO_PERMISSION ->
                shizukuStatusView.text = if (botConnection.isPermissionDenied) {
                    "Shizuku: izin ditolak"
                } else {
                    "Shizuku: aktif — tekan Hubungkan Shizuku"
                }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 48, 40, 32)
        }

        root.addView(TextView(this).apply {
            text = "RoboRok — Rise of Kingdoms Bot"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
        })

        // ---- Koneksi ----
        root.addView(sectionHeader("Koneksi"))
        root.addView(TextView(this).apply {
            text = "Butuh: aplikasi Shizuku terpasang & aktif, lalu izin diberikan ke RoboRok."
            textSize = 13f
        })
        shizukuStatusView = TextView(this).apply {
            text = "Shizuku: belum terhubung"
            textSize = 14f
        }
        root.addView(shizukuStatusView)
        root.addView(Button(this).apply {
            text = "Hubungkan Shizuku"
            setOnClickListener { connectShizuku() }
        })

        overlayStatusView = TextView(this).apply {
            text = "Overlay: nonaktif"
            textSize = 14f
        }
        root.addView(overlayStatusView)
        overlaySwitch = Switch(this).apply {
            text = "Ikon mengambang (overlay)"
            textSize = 14f
        }
        root.addView(overlaySwitch)

        // ---- Vision ----
        root.addView(sectionHeader("Vision"))
        root.addView(TextView(this).apply {
            text = "Provider deteksi (vision_provider)"
            textSize = 13f
        })
        providerSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_item, PROVIDER_LABELS
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
        }
        root.addView(providerSpinner)
        apiKeyInput = EditText(this).apply {
            hint = "Roboflow API key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        root.addView(apiKeyInput)
        geminiKeyInput = EditText(this).apply {
            hint = "Gemini API key (gratis dari Google AI Studio)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        root.addView(geminiKeyInput)
        civInput = EditText(this).apply {
            hint = "Peradaban (cth: china)"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        root.addView(civInput)

        // ---- Fitur ----
        root.addView(sectionHeader("Fitur"))
        for (feature in FEATURES) {
            val sw = Switch(this).apply {
                text = "${feature.label}  (${feature.key})"
                textSize = 14f
            }
            featureSwitches[feature.key] = sw
            root.addView(sw)
        }

        // ---- Pengaturan ----
        root.addView(sectionHeader("Pengaturan"))
        root.addView(TextView(this).apply {
            text = "Level barbarian (barbarian_level)"
            textSize = 13f
        })
        barbLevelInput = EditText(this).apply {
            hint = "1"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        root.addView(barbLevelInput)
        root.addView(TextView(this).apply {
            text = "Jenis resource gathering (gather_resource_type)"
            textSize = 13f
        })
        gatherTypeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity, android.R.layout.simple_spinner_item, GATHER_TYPES
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
        }
        root.addView(gatherTypeSpinner)

        // ---- Bot ----
        root.addView(sectionHeader("Bot"))
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        btnRow.addView(Button(this).apply {
            text = "Mulai Bot"
            setOnClickListener { startBot() }
        })
        btnRow.addView(Button(this).apply {
            text = "Stop"
            setOnClickListener {
                botConnection.stopBot()
                setStatus("Bot dihentikan.")
                refreshLog()
            }
        })
        root.addView(btnRow)

        statusView = TextView(this).apply {
            text = "Status: belum terhubung."
            textSize = 14f
            setPadding(0, 16, 0, 8)
        }
        root.addView(statusView)

        logView = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
        }
        root.addView(
            ScrollView(this).apply { addView(logView) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 600)
        )

        setContentView(ScrollView(this).apply { addView(root) })

        restorePrefs()
        attachSaveListeners()
        botConnection = BotConnection.get(this)
        botConnection.addListener(connectionListener)
        renderConnectionState()
        showStoredCrashReport()
    }

    private fun sectionHeader(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(0, 36, 0, 8)
    }

    override fun onResume() {
        super.onResume()
        updateOverlayStatus()
        // Re-read the shared connection state every time the screen comes
        // back, so the status catches up if Shizuku started while away.
        botConnection.refresh()
        renderConnectionState()
    }

    override fun onPause() {
        savePrefs()
        super.onPause()
    }

    override fun onDestroy() {
        if (::botConnection.isInitialized) {
            botConnection.removeListener(connectionListener)
        }
        super.onDestroy()
    }

    // ---- Crash report from a previous launch (written by RoborokApp) ----

    private fun showStoredCrashReport() {
        try {
            val file = RoborokApp.crashFile(this)
            if (!file.isFile || file.length() == 0L) return
            var trace = String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)
            // Clear first so a crash while showing it cannot loop forever.
            file.delete()
            if (trace.length > 12000) {
                trace = trace.substring(0, 12000) + "\n…(dipotong)"
            }
            logView.text = "=== Laporan error terakhir ===\n" + trace
            val text = TextView(this).apply {
                this.text = trace
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setPadding(40, 24, 40, 24)
            }
            AlertDialog.Builder(this)
                .setTitle("Laporan error terakhir")
                .setView(ScrollView(this).apply { addView(text) })
                .setPositiveButton("Tutup", null)
                .show()
        } catch (_: Exception) {
            // The reporter must never crash the launch it is reporting on.
        }
    }

    // ---- Persistence (SharedPreferences) ----

    private fun restorePrefs() {
        val provider = prefs.getString("vision_provider", "roboflow")
        val providerIdx = PROVIDER_VALUES.indexOf(provider)
        if (providerIdx >= 0) providerSpinner.setSelection(providerIdx)
        apiKeyInput.setText(prefs.getString("api_key", ""))
        geminiKeyInput.setText(prefs.getString("gemini_api_key", ""))
        civInput.setText(prefs.getString("civilization", "china"))
        for (feature in FEATURES) {
            featureSwitches[feature.key]?.isChecked =
                prefs.getBoolean(feature.key, feature.default)
        }
        barbLevelInput.setText(prefs.getInt("barbarian_level", 1).toString())
        overlaySwitch.isChecked = prefs.getBoolean("overlay_enabled", false)
        val gather = prefs.getString("gather_resource_type", "any")
        val idx = GATHER_TYPES.indexOf(gather)
        if (idx >= 0) gatherTypeSpinner.setSelection(idx)
    }

    private fun attachSaveListeners() {
        for ((_, sw) in featureSwitches) {
            sw.setOnCheckedChangeListener { _, _ -> savePrefs() }
        }
        // Attached here (after restorePrefs) so restoring the saved state
        // does not trigger the permission flow.
        overlaySwitch.setOnCheckedChangeListener { _, isChecked -> onOverlayToggle(isChecked) }
        gatherTypeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                savePrefs()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        providerSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                savePrefs()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun selectedProvider(): String {
        val pos = providerSpinner.selectedItemPosition
        return if (pos in PROVIDER_VALUES.indices) PROVIDER_VALUES[pos] else "roboflow"
    }

    private fun savePrefs() {
        val civ = civInput.text.toString().trim()
        with(prefs.edit()) {
            putString("vision_provider", selectedProvider())
            putString("api_key", apiKeyInput.text.toString().trim())
            putString("gemini_api_key", geminiKeyInput.text.toString().trim())
            putString("civilization", civ.ifEmpty { "china" })
            for ((key, sw) in featureSwitches) {
                putBoolean(key, sw.isChecked)
            }
            putInt("barbarian_level", parseBarbLevel())
            putString(
                "gather_resource_type",
                gatherTypeSpinner.selectedItem?.toString() ?: "any"
            )
            apply()
        }
    }

    private fun parseBarbLevel(): Int =
        barbLevelInput.text.toString().trim().toIntOrNull()?.coerceAtLeast(1) ?: 1

    // ---- Shizuku / bot control ----

    private fun setStatus(text: String) {
        statusView.text = "Status: $text"
    }

    private fun connectShizuku() {
        // The whole sequence (binder check, permission request, bind)
        // lives in BotConnection, shared with the overlay panel. The state
        // listener re-renders the status text as it progresses; here we
        // only translate the immediate outcome into the detail line.
        when (botConnection.connect()) {
            BotConnection.ConnectResult.READY ->
                setStatus("Sudah terhubung.")
            BotConnection.ConnectResult.NO_BINDER ->
                setStatus("Shizuku belum aktif. Buka aplikasi Shizuku dan aktifkan dulu (wireless debugging / ADB), lalu coba lagi.")
            BotConnection.ConnectResult.PERMISSION_REQUESTED -> {
                shizukuStatusView.text = "Shizuku: menunggu izin…"
                setStatus("Menunggu izin Shizuku…")
            }
            BotConnection.ConnectResult.CONNECTING ->
                setStatus("Menghubungkan ke proses Shizuku…")
            BotConnection.ConnectResult.ERROR -> {
                shizukuStatusView.text = "Shizuku: error"
                setStatus("Gagal menghubungi Shizuku: " + botConnection.lastErrorMessage)
            }
        }
    }

    // ---- Floating overlay ----

    private fun onOverlayToggle(enabled: Boolean) {
        prefs.edit().putBoolean("overlay_enabled", enabled).apply()
        if (!enabled) {
            stopService(Intent(this, OverlayService::class.java))
            overlayStatusView.text = "Overlay: nonaktif"
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            // Ask for the "display over other apps" permission; onResume
            // picks it up once granted.
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            overlayStatusView.text =
                "Overlay: berikan izin \"Tampil di atas aplikasi lain\", lalu kembali ke sini."
            return
        }
        startOverlayService()
    }

    private fun startOverlayService() {
        try {
            startForegroundService(Intent(this, OverlayService::class.java))
            overlayStatusView.text = "Overlay: aktif"
        } catch (e: RuntimeException) {
            // ForegroundServiceStartNotAllowedException and MIUI quirks
            // land here; the toggle stays on and the next onResume retries.
            overlayStatusView.text = "Overlay: gagal dimulai (" + e.message + ")"
        }
    }

    private fun updateOverlayStatus() {
        if (!::overlayStatusView.isInitialized) return
        if (!prefs.getBoolean("overlay_enabled", false)) {
            overlayStatusView.text = "Overlay: nonaktif"
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            overlayStatusView.text =
                "Overlay: izin belum diberikan — matikan lalu nyalakan lagi saklarnya untuk membuka pengaturan izin."
            return
        }
        if (!OverlayService.running) {
            startOverlayService()
        } else {
            overlayStatusView.text = "Overlay: aktif"
        }
    }

    private fun startBot() {
        savePrefs()
        if (!botConnection.isReady()) {
            setStatus("Belum terhubung ke Shizuku. Tekan \"Hubungkan Shizuku\" dulu.")
            return
        }
        // The key that must be filled depends on the vision provider:
        // gemini needs only its own key; roboflow and hybrid need the
        // Roboflow key (hybrid uses Gemini only as a top-up).
        if (selectedProvider() == "gemini") {
            val geminiKey = geminiKeyInput.text.toString().trim()
            if (geminiKey.isEmpty()) {
                setStatus("Isi Gemini API key dulu (gratis dari Google AI Studio).")
                return
            }
        } else {
            val key = apiKeyInput.text.toString().trim()
            if (key.isEmpty() || key == "YOUR_API_KEY_HERE") {
                setStatus("Isi Roboflow API key dulu.")
                return
            }
        }
        when (botConnection.startBot(buildConfig())) {
            0 -> setStatus("Bot dimulai. Buka Rise of Kingdoms, bot akan mengambil alih.")
            1 -> setStatus("Bot sudah berjalan.")
            else -> setStatus("Gagal memulai bot — lihat log.")
        }
        refreshLog()
        scheduleLogRefresh()
    }

    private fun scheduleLogRefresh() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                refreshLog()
                if (botConnection.isRunning()) {
                    handler.postDelayed(this, 3000)
                }
            }
        }, 3000)
    }

    private fun refreshLog() {
        val log = botConnection.tailLog(6000)
        if (log != null) {
            logView.text = log
        }
    }

    // The config JSON is built by BotConfig from the persisted preferences,
    // so MainActivity and OverlayService emit identical config. startBot()
    // calls savePrefs() first, so the current UI state is already persisted.
    private fun buildConfig(): String = BotConfig.build(prefs)
}
