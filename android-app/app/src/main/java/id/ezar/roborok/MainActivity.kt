package id.ezar.roborok

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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

class MainActivity : Activity() {

    // Per-instance feature flags from the Go core's InstanceConfig
    // (internal/utils/config.go), in display order: config key, label, default.
    private data class Feature(val key: String, val label: String, val default: Boolean)

    companion object {
        private const val PREFS_NAME = "roborok_prefs"
        private val GATHER_TYPES = arrayOf("any", "food", "wood", "stone", "gold")

        // Vision providers from the Go core's GlobalConfig (vision_provider):
        // short segment labels next to the config values they map to.
        private val PROVIDER_VALUES = arrayOf("roboflow", "gemini", "hybrid")
        private val PROVIDER_SEGMENT_LABELS = arrayOf("Roboflow", "Gemini", "Hybrid")
        private val FEATURES = listOf(
            Feature("claim_quests", "Klaim quest", true),
            Feature("claim_only_main_quest", "Hanya quest utama", false),
            Feature("enable_scout_micromanagement", "Manajemen scout", true),
            Feature("collect_resources", "Kumpulkan resource kota", true),
            Feature("gather_resources", "Gathering di map", true),
            Feature("farm_barbarians", "Farm barbarian", true),
            Feature("produce_materials", "Produksi material (blacksmith)", true),
            Feature("buy_mystery_merchant", "Mystery merchant", true),
            Feature("upgrade_buildings_enabled", "Upgrade bangunan otomatis", false),
            Feature("enable_captcha_guard", "Penjaga captcha (jeda otomatis)", true)
        )
    }

    private lateinit var prefs: SharedPreferences
    private var providerIndex = 0
    private val providerSegments = arrayOfNulls<TextView>(PROVIDER_VALUES.size)
    private lateinit var apiKeyInput: EditText
    private lateinit var geminiKeyInput: EditText
    private lateinit var civInput: EditText
    private var barbLevel = 1
    private lateinit var barbLevelView: TextView
    private lateinit var gatherTypeSpinner: Spinner
    private val featureSwitches = LinkedHashMap<String, Switch>()
    private lateinit var pillView: LinearLayout
    private var pillDotBg: GradientDrawable? = null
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
            BotConnection.State.READY -> {
                shizukuStatusView.text = "Shizuku: terhubung"
                stylePill(Ui.SUCCESS_CONTAINER, Ui.ON_SUCCESS_CONTAINER, Ui.SUCCESS)
            }
            BotConnection.State.NO_BINDER -> {
                shizukuStatusView.text = "Shizuku: belum aktif"
                stylePill(Ui.CARD_HIGHEST, Ui.TEXT_VAR, Ui.ERROR)
            }
            BotConnection.State.BINDER_NO_PERMISSION -> {
                // Short state labels only: the pill lives on its own row
                // now, and the "what to do next" guidance stays in the
                // Koneksi subtitle and the Bot status line below.
                shizukuStatusView.text = if (botConnection.isPermissionDenied) {
                    "Shizuku: izin ditolak"
                } else if (botConnection.isConnecting) {
                    "Shizuku: menghubungkan…"
                } else {
                    "Shizuku: aktif"
                }
                stylePill(Ui.WARNING_CONTAINER, Ui.ON_WARNING_CONTAINER, Ui.WARNING)
            }
        }
    }

    private fun stylePill(bg: Int, textColor: Int, dotColor: Int) {
        if (!::pillView.isInitialized) return
        pillView.background = Ui.pillBg(this, bg)
        shizukuStatusView.setTextColor(textColor)
        pillDotBg?.setColor(dotColor)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        val decor = window.decorView
        decor.systemUiVisibility = decor.systemUiVisibility and
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and
            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
            setBackgroundColor(Ui.BG)
        }

        // ---- Header: icon tile + title, status pill on its own row ----
        // The pill used to sit beside the title in one horizontal row,
        // where its wrap-content width was unbounded: the long state text
        // ("Shizuku: aktif — tekan Hubungkan Shizuku") pushed the pill
        // past the right edge of a 360dp screen and clipped. Stacked on
        // its own row, left-aligned, the pill gets the full content
        // width and the short state texts always fit.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(TextView(this).apply {
            text = "R"
            gravity = Gravity.CENTER
            textSize = 20f
            typeface = Ui.headingFont(this@MainActivity)
            setTextColor(Ui.ON_PRIMARY_CONTAINER)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Ui.PRIMARY_CONTAINER)
                cornerRadius = dp(12).toFloat()
            }
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        headerRow.addView(TextView(this).apply {
            text = "RoboRok"
            textSize = 24f
            typeface = Ui.headingFont(this@MainActivity)
            setTextColor(Ui.TEXT)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(10) })
        header.addView(headerRow)

        pillView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = Ui.pillBg(this@MainActivity, Ui.CARD_HIGHEST)
        }
        pillDotBg = Ui.circleBg(Ui.ERROR)
        pillView.addView(View(this).apply {
            background = pillDotBg
        }, LinearLayout.LayoutParams(dp(8), dp(8)))
        shizukuStatusView = TextView(this).apply {
            text = "Shizuku: belum aktif"
            textSize = 12f
            typeface = Ui.bodySemiFont(this@MainActivity)
            setTextColor(Ui.TEXT_VAR)
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(296)
        }
        pillView.addView(shizukuStatusView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(6) })
        header.addView(pillView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        root.addView(header)

        // ---- Koneksi ----
        val koneksi = card()
        koneksi.addView(cardTitle("Koneksi"))
        koneksi.addView(bodyText(
            "Butuh: aplikasi Shizuku terpasang & aktif, lalu izin diberikan ke RoboRok.",
            13f, Ui.TEXT_VAR
        ).apply { setPadding(0, 0, 0, dp(12)) })

        koneksi.addView(Button(this).apply {
            text = "Hubungkan Shizuku"
            Ui.stylePillButton(this@MainActivity, this, Ui.PRIMARY_CONTAINER, Ui.ON_PRIMARY_CONTAINER)
            textSize = 14f
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setOnClickListener { connectShizuku() }
        }, matchWrap())

        val overlayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        overlayRow.addView(
            bodyText("Ikon mengambang (overlay)", 14f, Ui.TEXT),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        overlaySwitch = Switch(this).apply { Ui.styleSwitch(this) }
        overlayRow.addView(overlaySwitch)
        koneksi.addView(overlayRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        overlayStatusView = bodyText("Overlay: nonaktif", 12f, Ui.TEXT_VAR).apply {
            setPadding(0, dp(4), 0, 0)
        }
        koneksi.addView(overlayStatusView)
        root.addView(koneksi)

        // ---- Vision ----
        val vision = card()
        vision.addView(cardTitle("Vision"))

        val segTrack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Ui.segmentTrackBg(this@MainActivity)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        for (i in PROVIDER_SEGMENT_LABELS.indices) {
            val seg = TextView(this).apply {
                text = PROVIDER_SEGMENT_LABELS[i]
                gravity = Gravity.CENTER
                textSize = 12f
                typeface = Ui.bodySemiFont(this@MainActivity)
                setPadding(0, dp(8), 0, dp(8))
                setOnClickListener {
                    providerIndex = i
                    styleSegments()
                    savePrefs()
                }
            }
            providerSegments[i] = seg
            segTrack.addView(seg, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        vision.addView(segTrack)
        styleSegments()

        vision.addView(fieldLabel("Roboflow API key"))
        apiKeyInput = styledEditText(true).apply {
            hint = "Roboflow API key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        vision.addView(apiKeyInput)

        vision.addView(fieldLabel("Gemini API key"))
        geminiKeyInput = styledEditText(true).apply {
            hint = "Gemini API key (gratis dari Google AI Studio)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        vision.addView(geminiKeyInput)

        vision.addView(fieldLabel("Peradaban"))
        civInput = styledEditText(false).apply {
            hint = "Peradaban (cth: china)"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        vision.addView(civInput)
        root.addView(vision)

        // ---- Fitur ----
        val fitur = card()
        fitur.addView(cardTitle("Fitur"))
        var firstRow = true
        for (feature in FEATURES) {
            if (!firstRow) fitur.addView(divider())
            firstRow = false
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
                minimumHeight = dp(48)
            }
            row.addView(
                bodyText(feature.label, 14f, Ui.TEXT),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            val sw = Switch(this).apply { Ui.styleSwitch(this) }
            featureSwitches[feature.key] = sw
            row.addView(sw)
            fitur.addView(row)
        }
        root.addView(fitur)

        // ---- Pengaturan ----
        val pengaturan = card()
        pengaturan.addView(cardTitle("Pengaturan"))

        val barbRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        barbRow.addView(
            bodyText("Level barbarian", 14f, Ui.TEXT),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        val stepper = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.inputBg(this@MainActivity)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        stepper.addView(stepButton("−").apply {
            setOnClickListener {
                if (barbLevel > 1) {
                    barbLevel--
                    barbLevelView.text = barbLevel.toString()
                    savePrefs()
                }
            }
        })
        barbLevelView = TextView(this).apply {
            text = "1"
            gravity = Gravity.CENTER
            textSize = 14f
            typeface = Ui.bodySemiFont(this@MainActivity)
            setTextColor(Ui.TEXT)
            minWidth = dp(40)
        }
        stepper.addView(barbLevelView)
        stepper.addView(stepButton("+").apply {
            setOnClickListener {
                if (barbLevel < 99) {
                    barbLevel++
                    barbLevelView.text = barbLevel.toString()
                    savePrefs()
                }
            }
        })
        barbRow.addView(stepper)
        pengaturan.addView(barbRow)

        val gatherRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        gatherRow.addView(
            bodyText("Jenis resource gathering", 14f, Ui.TEXT),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        val spinnerBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.inputBg(this@MainActivity)
            setPadding(dp(12), dp(4), dp(10), dp(4))
        }
        gatherTypeSpinner = Spinner(this).apply {
            background = null
            adapter = object : ArrayAdapter<String>(
                this@MainActivity, android.R.layout.simple_spinner_item, GATHER_TYPES
            ) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val v = super.getView(position, convertView, parent) as TextView
                    v.setTextColor(Ui.TEXT)
                    v.typeface = Ui.bodyFont(this@MainActivity)
                    v.textSize = 14f
                    return v
                }

                override fun getDropDownView(
                    position: Int, convertView: View?, parent: ViewGroup
                ): View {
                    val v = super.getDropDownView(position, convertView, parent) as TextView
                    v.setTextColor(Ui.TEXT)
                    v.typeface = Ui.bodyFont(this@MainActivity)
                    v.textSize = 14f
                    v.setBackgroundColor(Ui.CARD_HIGH)
                    v.setPadding(dp(16), dp(12), dp(16), dp(12))
                    return v
                }
            }.apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setPopupBackgroundDrawable(ColorDrawable(Ui.CARD_HIGH))
        }
        spinnerBox.addView(gatherTypeSpinner, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        spinnerBox.addView(TextView(this).apply {
            text = "▾"
            textSize = 12f
            setTextColor(Ui.TEXT_VAR)
        })
        gatherRow.addView(spinnerBox)
        pengaturan.addView(gatherRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })
        root.addView(pengaturan)

        // ---- Bot ----
        val bot = card()
        bot.addView(cardTitle("Bot"))
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        btnRow.addView(Button(this).apply {
            text = "Mulai Bot"
            Ui.stylePillButton(this@MainActivity, this, Ui.PRIMARY, Ui.ON_PRIMARY)
            textSize = 15f
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { startBot() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        btnRow.addView(Button(this).apply {
            text = "Stop"
            Ui.stylePillButton(this@MainActivity, this, Ui.ERROR_CONTAINER, Ui.ON_ERROR_CONTAINER)
            textSize = 15f
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener {
                botConnection.stopBot()
                setStatus("Bot dihentikan.")
                refreshLog()
            }
        }, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { leftMargin = dp(12) })
        bot.addView(btnRow)

        statusView = bodyText("Status: belum terhubung.", 14f, Ui.TEXT).apply {
            setPadding(0, dp(12), 0, dp(12))
            // Opaque background in the card's own color, so every repaint
            // fully erases the previous glyphs instead of drawing over them.
            setBackgroundColor(Ui.CARD)
        }
        bot.addView(statusView)

        val logPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.insetBg(this@MainActivity)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        logPanel.addView(bodyText("Log aktivitas", 12f, Ui.TEXT_VAR).apply {
            typeface = Ui.bodySemiFont(this@MainActivity)
            setPadding(0, 0, 0, dp(6))
        })
        logView = TextView(this).apply {
            textSize = 11f
            typeface = Ui.monoFont(this@MainActivity)
            setTextColor(Ui.TEXT_VAR)
            setBackgroundColor(Ui.BG)
        }
        logPanel.addView(
            ScrollView(this).apply { addView(logView) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220))
        )
        bot.addView(logPanel)
        root.addView(bot)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Ui.BG)
            addView(root)
        })

        restorePrefs()
        attachSaveListeners()
        botConnection = BotConnection.get(this)
        botConnection.addListener(connectionListener)
        renderConnectionState()
        showStoredCrashReport()
    }

    // ---- Stitch layout helpers ----

    private fun dp(value: Int): Int = Ui.dp(this, value)

    private fun matchWrap(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.cardBg(this@MainActivity)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        layoutParams = matchWrap().apply { topMargin = dp(12) }
    }

    private fun cardTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 16f
        typeface = Ui.bodySemiFont(this@MainActivity)
        setTextColor(Ui.TEXT)
        setPadding(0, 0, 0, dp(12))
    }

    private fun bodyText(text: String, sizeSp: Float, color: Int): TextView =
        TextView(this).apply {
            this.text = text
            textSize = sizeSp
            typeface = Ui.bodyFont(this@MainActivity)
            setTextColor(color)
        }

    private fun fieldLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 12f
        typeface = Ui.bodySemiFont(this@MainActivity)
        setTextColor(Ui.TEXT_VAR)
        setPadding(0, dp(14), 0, dp(4))
    }

    private fun styledEditText(mono: Boolean): EditText = EditText(this).apply {
        background = Ui.inputBg(this@MainActivity)
        setTextColor(Ui.TEXT)
        setHintTextColor(Ui.TEXT_VAR)
        textSize = 14f
        typeface = if (mono) Ui.monoFont(this@MainActivity) else Ui.bodyFont(this@MainActivity)
        setPadding(dp(12), dp(10), dp(12), dp(10))
    }

    private fun stepButton(text: String): Button = Button(this).apply {
        this.text = text
        textSize = 16f
        setTextColor(Ui.TEXT)
        typeface = Ui.bodySemiFont(this@MainActivity)
        isAllCaps = false
        background = Ui.circleBg(Ui.CARD_HIGHEST)
        setPadding(0, 0, 0, 0)
        minWidth = 0
        minimumWidth = 0
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(Ui.DIVIDER)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, maxOf(1, dp(1))
        )
    }

    private fun styleSegments() {
        for (i in providerSegments.indices) {
            val seg = providerSegments[i] ?: continue
            if (i == providerIndex) {
                seg.background = Ui.pillBg(this, Ui.PRIMARY_CONTAINER)
                seg.setTextColor(Ui.ON_PRIMARY_CONTAINER)
            } else {
                seg.background = null
                seg.setTextColor(Ui.TEXT_VAR)
            }
        }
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
                typeface = Ui.monoFont(this@MainActivity)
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
        providerIndex = PROVIDER_VALUES.indexOf(provider).coerceAtLeast(0)
        styleSegments()
        apiKeyInput.setText(prefs.getString("api_key", ""))
        geminiKeyInput.setText(prefs.getString("gemini_api_key", ""))
        civInput.setText(prefs.getString("civilization", "china"))
        for (feature in FEATURES) {
            featureSwitches[feature.key]?.isChecked =
                prefs.getBoolean(feature.key, feature.default)
        }
        barbLevel = maxOf(1, prefs.getInt("barbarian_level", 1))
        barbLevelView.text = barbLevel.toString()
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
    }

    private fun selectedProvider(): String =
        if (providerIndex in PROVIDER_VALUES.indices) PROVIDER_VALUES[providerIndex]
        else "roboflow"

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
            putInt("barbarian_level", maxOf(1, barbLevel))
            putString(
                "gather_resource_type",
                gatherTypeSpinner.selectedItem?.toString() ?: "any"
            )
            apply()
        }
    }

    // ---- Shizuku / bot control ----

    // The Bot status line has exactly one writer: setStatus(). Callers
    // (click handlers, the BotConnection listener) only stage the next
    // text here; the staged value is applied once, posted to the view's
    // own queue, so a burst of state changes collapses into a single
    // repaint instead of successive setText calls drawing over each
    // other (the "Belum terhubung.ke Shizuku" glyph collision).
    private var pendingStatusText: String? = null
    private val statusWriter = Runnable {
        if (::statusView.isInitialized) {
            pendingStatusText?.let { statusView.text = it }
        }
    }

    private fun setStatus(text: String) {
        val full = "Status: $text"
        if (full == pendingStatusText) return
        pendingStatusText = full
        if (::statusView.isInitialized) {
            statusView.removeCallbacks(statusWriter)
            statusView.post(statusWriter)
        }
    }

    private fun connectShizuku() {
        // The whole sequence (binder check, permission request, bind)
        // lives in BotConnection, shared with the overlay panel. The state
        // listener re-renders the status text as it progresses; here we
        // only translate the immediate outcome into the detail line. The
        // header pill is written solely by renderConnectionState() so the
        // two can never fight over it.
        when (botConnection.connect()) {
            BotConnection.ConnectResult.READY ->
                setStatus("Sudah terhubung.")
            BotConnection.ConnectResult.NO_BINDER ->
                setStatus("Shizuku belum aktif. Buka aplikasi Shizuku dan aktifkan dulu (wireless debugging / ADB), lalu coba lagi.")
            BotConnection.ConnectResult.PERMISSION_REQUESTED ->
                setStatus("Menunggu izin Shizuku…")
            BotConnection.ConnectResult.CONNECTING ->
                setStatus("Menghubungkan ke proses Shizuku…")
            BotConnection.ConnectResult.ERROR ->
                setStatus("Gagal menghubungi Shizuku: " + botConnection.lastErrorMessage)
        }
        renderConnectionState()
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
