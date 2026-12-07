package id.ezar.roborok

import android.app.Activity
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku

class MainActivity : Activity() {

    // Per-instance feature flags from the Go core's InstanceConfig
    // (internal/utils/config.go), in display order: config key, label, default.
    private data class Feature(val key: String, val label: String, val default: Boolean)

    companion object {
        private const val PREFS_NAME = "roborok_prefs"
        private val GATHER_TYPES = arrayOf("any", "food", "wood", "stone", "gold")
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
    private lateinit var apiKeyInput: EditText
    private lateinit var civInput: EditText
    private lateinit var barbLevelInput: EditText
    private lateinit var gatherTypeSpinner: Spinner
    private val featureSwitches = LinkedHashMap<String, Switch>()
    private lateinit var shizukuStatusView: TextView
    private lateinit var statusView: TextView
    private lateinit var logView: TextView
    private var service: IRoborokService? = null
    private val handler = Handler(Looper.getMainLooper())

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = IRoborokService.Stub.asInterface(binder)
            shizukuStatusView.text = "Shizuku: terhubung"
            setStatus("Terhubung ke proses Shizuku. Siap jalan.")
            refreshLog()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            shizukuStatusView.text = "Shizuku: terputus"
            setStatus("Proses Shizuku terputus.")
        }
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            bindService()
        } else {
            shizukuStatusView.text = "Shizuku: izin ditolak"
            setStatus("Izin Shizuku ditolak.")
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

        // ---- Roboflow ----
        root.addView(sectionHeader("Roboflow"))
        apiKeyInput = EditText(this).apply {
            hint = "Roboflow API key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        root.addView(apiKeyInput)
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
                service?.stopBot()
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
        Shizuku.addRequestPermissionResultListener(permissionListener)
    }

    private fun sectionHeader(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(0, 36, 0, 8)
    }

    override fun onPause() {
        savePrefs()
        super.onPause()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        super.onDestroy()
    }

    // ---- Persistence (SharedPreferences) ----

    private fun restorePrefs() {
        apiKeyInput.setText(prefs.getString("api_key", ""))
        civInput.setText(prefs.getString("civilization", "china"))
        for (feature in FEATURES) {
            featureSwitches[feature.key]?.isChecked =
                prefs.getBoolean(feature.key, feature.default)
        }
        barbLevelInput.setText(prefs.getInt("barbarian_level", 1).toString())
        val gather = prefs.getString("gather_resource_type", "any")
        val idx = GATHER_TYPES.indexOf(gather)
        if (idx >= 0) gatherTypeSpinner.setSelection(idx)
    }

    private fun attachSaveListeners() {
        for ((_, sw) in featureSwitches) {
            sw.setOnCheckedChangeListener { _, _ -> savePrefs() }
        }
        gatherTypeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                savePrefs()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun savePrefs() {
        val civ = civInput.text.toString().trim()
        with(prefs.edit()) {
            putString("api_key", apiKeyInput.text.toString().trim())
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
        if (!Shizuku.pingBinder()) {
            shizukuStatusView.text = "Shizuku: belum aktif"
            setStatus("Shizuku belum aktif. Buka aplikasi Shizuku dan aktifkan dulu (wireless debugging / ADB), lalu coba lagi.")
            return
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            bindService()
        } else {
            Shizuku.requestPermission(0)
            shizukuStatusView.text = "Shizuku: menunggu izin…"
            setStatus("Menunggu izin Shizuku…")
        }
    }

    private fun bindService() {
        if (service != null) {
            setStatus("Sudah terhubung.")
            return
        }
        val args = Shizuku.UserServiceArgs(
            ComponentName(packageName, RoborokService::class.java.name)
        ).daemon(false).processNameSuffix("bot").debuggable(false).version(1)
        Shizuku.bindUserService(args, connection)
        setStatus("Menghubungkan ke proses Shizuku…")
    }

    private fun startBot() {
        savePrefs()
        val svc = service
        if (svc == null) {
            setStatus("Belum terhubung ke Shizuku. Tekan \"Hubungkan Shizuku\" dulu.")
            return
        }
        val key = apiKeyInput.text.toString().trim()
        if (key.isEmpty() || key == "YOUR_API_KEY_HERE") {
            setStatus("Isi Roboflow API key dulu.")
            return
        }
        val binaryPath = applicationInfo.nativeLibraryDir + "/libroborok.so"
        when (svc.startBot(buildConfig(), binaryPath)) {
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
                if (service?.isRunning == true) {
                    handler.postDelayed(this, 3000)
                }
            }
        }, 3000)
    }

    private fun refreshLog() {
        try {
            logView.text = service?.tailLog(6000) ?: logView.text
        } catch (_: Exception) {
        }
    }

    // buildConfig reads the current UI state (fields, switches, spinner).
    private fun buildConfig(): String {
        val buildingLevels = JSONObject()
        for (b in listOf(
            "city_hall", "barracks", "archery_range", "stable", "siege_workshop", "academy"
        )) buildingLevels.put(b, 25)
        val troopLevels = JSONObject()
        for (t in listOf("infantry", "archers", "cavalry", "siege")) troopLevels.put(t, 0)

        val civ = civInput.text.toString().trim().ifEmpty { "china" }
        val instance = JSONObject().apply {
            put("device_id", "local")
            put("preferred_civilization", civ)
            for ((key, sw) in featureSwitches) {
                put(key, sw.isChecked)
            }
        }

        val root = JSONObject()
        root.put("global", JSONObject().apply {
            put("roboflow_api_key", apiKeyInput.text.toString().trim())
            put("roboflow_tutorial_model_id", "rok_tutorial/1")
            put("roboflow_gameplay_model_id", "rok_gameplay/1")
            put("refresh_interval_ms", 1000)
            put("report_endpoint", "http://localhost:3000/api/stats")
            put("reporting_interval_s", 300)
        })
        root.put("instances", JSONObject().apply {
            put("phone", instance)
        })
        root.put("gameplay", JSONObject().apply {
            put("adb_path", "local")
            put("barbarian_level", parseBarbLevel())
            put(
                "gather_resource_type",
                gatherTypeSpinner.selectedItem?.toString() ?: "any"
            )
            put("startup_tasks", JSONArray(listOf("clear_trees", "recruit_second_builder")))
            put("max_city_hall_level", 25)
            put("preferred_alliance", "")
            put("join_random_alliance", true)
            put(
                "research_path",
                JSONArray(listOf("agriculture", "military_science", "iron_working", "mathematics"))
            )
            put("building_levels", buildingLevels)
            put("troop_levels", troopLevels)
        })
        return root.toString()
    }
}
