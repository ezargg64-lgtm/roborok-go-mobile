package id.ezar.roborok

import android.app.Activity
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku

class MainActivity : Activity() {

    private lateinit var apiKeyInput: EditText
    private lateinit var civInput: EditText
    private lateinit var statusView: TextView
    private lateinit var logView: TextView
    private var service: IRoborokService? = null
    private val handler = Handler(Looper.getMainLooper())

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = IRoborokService.Stub.asInterface(binder)
            setStatus("Terhubung ke proses Shizuku. Siap jalan.")
            refreshLog()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            setStatus("Proses Shizuku terputus.")
        }
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            bindService()
        } else {
            setStatus("Izin Shizuku ditolak.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 48, 40, 32)
        }

        root.addView(TextView(this).apply {
            text = "RoboRok — Rise of Kingdoms Bot"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "Butuh: aplikasi Shizuku terpasang & aktif, lalu izin diberikan ke RoboRok."
            textSize = 13f
        })

        apiKeyInput = EditText(this).apply {
            hint = "Roboflow API key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        root.addView(apiKeyInput)

        civInput = EditText(this).apply {
            hint = "Peradaban (cth: china)"
            setText("china")
            inputType = InputType.TYPE_CLASS_TEXT
        }
        root.addView(civInput)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        btnRow.addView(Button(this).apply {
            text = "Hubungkan Shizuku"
            setOnClickListener { connectShizuku() }
        })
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
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )

        setContentView(root)
        Shizuku.addRequestPermissionResultListener(permissionListener)
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        super.onDestroy()
    }

    private fun setStatus(text: String) {
        statusView.text = "Status: $text"
    }

    private fun connectShizuku() {
        if (!Shizuku.pingBinder()) {
            setStatus("Shizuku belum aktif. Buka aplikasi Shizuku dan aktifkan dulu (wireless debugging / ADB), lalu coba lagi.")
            return
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            bindService()
        } else {
            Shizuku.requestPermission(0)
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
        val civ = civInput.text.toString().trim().ifEmpty { "china" }
        val binaryPath = applicationInfo.nativeLibraryDir + "/libroborok.so"
        when (svc.startBot(buildConfig(key, civ), binaryPath)) {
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

    private fun buildConfig(apiKey: String, civilization: String): String {
        val buildingLevels = JSONObject()
        for (b in listOf(
            "city_hall", "barracks", "archery_range", "stable", "siege_workshop", "academy"
        )) buildingLevels.put(b, 25)
        val troopLevels = JSONObject()
        for (t in listOf("infantry", "archers", "cavalry", "siege")) troopLevels.put(t, 0)

        val root = JSONObject()
        root.put("global", JSONObject().apply {
            put("roboflow_api_key", apiKey)
            put("roboflow_tutorial_model_id", "rok_tutorial/1")
            put("roboflow_gameplay_model_id", "rok_gameplay/1")
            put("refresh_interval_ms", 1000)
            put("report_endpoint", "http://localhost:3000/api/stats")
            put("reporting_interval_s", 300)
        })
        root.put("instances", JSONObject().apply {
            put("phone", JSONObject().apply {
                put("device_id", "local")
                put("preferred_civilization", civilization)
                put("claim_quests", true)
                put("claim_only_main_quest", false)
                put("enable_scout_micromanagement", true)
                put("collect_resources", true)
                put("gather_resources", true)
                put("farm_barbarians", true)
                put("enable_captcha_guard", true)
                // Detection-blocked in the core for now; keep off.
                put("produce_materials", false)
                put("buy_mystery_merchant", false)
            })
        })
        root.put("gameplay", JSONObject().apply {
            put("adb_path", "local")
            put("barbarian_level", 1)
            put("gather_resource_type", "any")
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
