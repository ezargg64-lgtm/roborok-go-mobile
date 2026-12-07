package id.ezar.roborok;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private static final String PREFS_NAME = "roborok_prefs";
    private static final String[] GATHER_TYPES = {"any", "food", "wood", "stone", "gold"};

    // Vision providers from the Go core's GlobalConfig (vision_provider):
    // display labels next to the config values they map to.
    private static final String[] PROVIDER_VALUES = {"roboflow", "gemini", "hybrid"};
    private static final String[] PROVIDER_LABELS = {
            "Roboflow", "Gemini (AI)", "Hybrid (Roboflow + Gemini)"};

    // Per-instance feature flags from the Go core's InstanceConfig
    // (internal/utils/config.go), in display order: {config key, label, default}.
    private static final Object[][] FEATURES = {
            {"claim_quests", "Klaim quest", true},
            {"claim_only_main_quest", "Hanya quest utama", false},
            {"enable_scout_micromanagement", "Manajemen scout", true},
            {"collect_resources", "Kumpulkan resource kota", true},
            {"gather_resources", "Gathering di map", true},
            {"farm_barbarians", "Farm barbarian", true},
            {"produce_materials", "Produksi material (blacksmith)", true},
            {"buy_mystery_merchant", "Mystery merchant", true},
            {"enable_captcha_guard", "Penjaga captcha (jeda otomatis)", true},
    };

    private SharedPreferences prefs;
    private Spinner providerSpinner;
    private EditText apiKeyInput;
    private EditText geminiKeyInput;
    private EditText civInput;
    private EditText barbLevelInput;
    private Spinner gatherTypeSpinner;
    private final Map<String, Switch> featureSwitches = new LinkedHashMap<>();
    private TextView shizukuStatusView;
    private TextView overlayStatusView;
    private Switch overlaySwitch;
    private TextView statusView;
    private TextView logView;
    private IRoborokService service;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = IRoborokService.Stub.asInterface(binder);
            shizukuStatusView.setText("Shizuku: terhubung");
            setStatus("Terhubung ke proses Shizuku. Siap jalan.");
            refreshLog();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            shizukuStatusView.setText("Shizuku: terputus");
            setStatus("Proses Shizuku terputus.");
        }
    };

    private final Shizuku.OnRequestPermissionResultListener permissionListener =
            (requestCode, grantResult) -> {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    bindService();
                } else {
                    shizukuStatusView.setText("Shizuku: izin ditolak");
                    setStatus("Izin Shizuku ditolak.");
                }
            };

    // Fires the moment the Shizuku server hands this process its binder
    // (e.g. Shizuku was started after RoboRok). Only updates the status
    // text; connecting still happens via the "Hubungkan Shizuku" button.
    private final Shizuku.OnBinderReceivedListener binderReceivedListener = () ->
            handler.post(() -> {
                if (service == null) {
                    shizukuStatusView.setText("Shizuku: aktif — tekan Hubungkan Shizuku");
                }
            });

    private final Shizuku.OnBinderDeadListener binderDeadListener = () ->
            handler.post(() -> {
                if (service == null) {
                    shizukuStatusView.setText("Shizuku: belum aktif");
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(40, 48, 40, 32);

        TextView title = new TextView(this);
        title.setText("RoboRok — Rise of Kingdoms Bot");
        title.setTextSize(20f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        // ---- Koneksi ----
        root.addView(sectionHeader("Koneksi"));
        TextView subtitle = new TextView(this);
        subtitle.setText("Butuh: aplikasi Shizuku terpasang & aktif, lalu izin diberikan ke RoboRok.");
        subtitle.setTextSize(13f);
        root.addView(subtitle);

        shizukuStatusView = new TextView(this);
        shizukuStatusView.setText("Shizuku: belum terhubung");
        shizukuStatusView.setTextSize(14f);
        root.addView(shizukuStatusView);

        Button connectBtn = new Button(this);
        connectBtn.setText("Hubungkan Shizuku");
        connectBtn.setOnClickListener(v -> connectShizuku());
        root.addView(connectBtn);

        overlayStatusView = new TextView(this);
        overlayStatusView.setText("Overlay: nonaktif");
        overlayStatusView.setTextSize(14f);
        root.addView(overlayStatusView);

        overlaySwitch = new Switch(this);
        overlaySwitch.setText("Ikon mengambang (overlay)");
        overlaySwitch.setTextSize(14f);
        root.addView(overlaySwitch);

        // ---- Vision ----
        root.addView(sectionHeader("Vision"));
        TextView providerLabel = new TextView(this);
        providerLabel.setText("Provider deteksi (vision_provider)");
        providerLabel.setTextSize(13f);
        root.addView(providerLabel);
        providerSpinner = new Spinner(this);
        ArrayAdapter<String> providerAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, PROVIDER_LABELS);
        providerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        providerSpinner.setAdapter(providerAdapter);
        root.addView(providerSpinner);

        apiKeyInput = new EditText(this);
        apiKeyInput.setHint("Roboflow API key");
        apiKeyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        root.addView(apiKeyInput);

        geminiKeyInput = new EditText(this);
        geminiKeyInput.setHint("Gemini API key (gratis dari Google AI Studio)");
        geminiKeyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        root.addView(geminiKeyInput);

        civInput = new EditText(this);
        civInput.setHint("Peradaban (cth: china)");
        civInput.setInputType(InputType.TYPE_CLASS_TEXT);
        root.addView(civInput);

        // ---- Fitur ----
        root.addView(sectionHeader("Fitur"));
        for (Object[] feature : FEATURES) {
            String key = (String) feature[0];
            Switch sw = new Switch(this);
            sw.setText(feature[1] + "  (" + key + ")");
            sw.setTextSize(14f);
            featureSwitches.put(key, sw);
            root.addView(sw);
        }

        // ---- Pengaturan ----
        root.addView(sectionHeader("Pengaturan"));
        TextView barbLabel = new TextView(this);
        barbLabel.setText("Level barbarian (barbarian_level)");
        barbLabel.setTextSize(13f);
        root.addView(barbLabel);
        barbLevelInput = new EditText(this);
        barbLevelInput.setHint("1");
        barbLevelInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        root.addView(barbLevelInput);

        TextView gatherLabel = new TextView(this);
        gatherLabel.setText("Jenis resource gathering (gather_resource_type)");
        gatherLabel.setTextSize(13f);
        root.addView(gatherLabel);
        gatherTypeSpinner = new Spinner(this);
        ArrayAdapter<String> gatherAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, GATHER_TYPES);
        gatherAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        gatherTypeSpinner.setAdapter(gatherAdapter);
        root.addView(gatherTypeSpinner);

        // ---- Bot ----
        root.addView(sectionHeader("Bot"));
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_HORIZONTAL);

        Button startBtn = new Button(this);
        startBtn.setText("Mulai Bot");
        startBtn.setOnClickListener(v -> startBot());
        btnRow.addView(startBtn);

        Button stopBtn = new Button(this);
        stopBtn.setText("Stop");
        stopBtn.setOnClickListener(v -> {
            if (service != null) {
                try {
                    service.stopBot();
                } catch (RemoteException ignored) {
                }
            }
            setStatus("Bot dihentikan.");
            refreshLog();
        });
        btnRow.addView(stopBtn);
        root.addView(btnRow);

        statusView = new TextView(this);
        statusView.setText("Status: belum terhubung.");
        statusView.setTextSize(14f);
        statusView.setPadding(0, 16, 0, 8);
        root.addView(statusView);

        logView = new TextView(this);
        logView.setTextSize(11f);
        logView.setTypeface(Typeface.MONOSPACE);
        ScrollView logScroll = new ScrollView(this);
        logScroll.addView(logView);
        root.addView(logScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 600));

        ScrollView pageScroll = new ScrollView(this);
        pageScroll.addView(root);
        setContentView(pageScroll);

        restorePrefs();
        attachSaveListeners();
        try {
            Shizuku.addRequestPermissionResultListener(permissionListener);
            Shizuku.addBinderReceivedListener(binderReceivedListener);
            Shizuku.addBinderDeadListener(binderDeadListener);
        } catch (Throwable ignored) {
            // Shizuku bookkeeping must never crash the launch.
        }
        showStoredCrashReport();
    }

    private TextView sectionHeader(String text) {
        TextView header = new TextView(this);
        header.setText(text);
        header.setTextSize(16f);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setPadding(0, 36, 0, 8);
        return header;
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateOverlayStatus();
        refreshShizukuBinderStatus();
    }

    // Re-read the binder state every time the screen comes back, so the
    // status text catches up if Shizuku started while we were away.
    private void refreshShizukuBinderStatus() {
        if (service != null) return; // user service already bound
        try {
            if (Shizuku.pingBinder()) {
                shizukuStatusView.setText("Shizuku: aktif — tekan Hubungkan Shizuku");
            } else {
                shizukuStatusView.setText("Shizuku: belum aktif");
            }
        } catch (Throwable ignored) {
            // Status text only; never let Shizuku break onResume.
        }
    }

    @Override
    protected void onPause() {
        savePrefs();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        try {
            Shizuku.removeRequestPermissionResultListener(permissionListener);
            Shizuku.removeBinderReceivedListener(binderReceivedListener);
            Shizuku.removeBinderDeadListener(binderDeadListener);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    // ---- Crash report from a previous launch (written by RoborokApp) ----

    private void showStoredCrashReport() {
        try {
            File file = RoborokApp.crashFile(this);
            if (!file.isFile() || file.length() == 0) return;
            String trace = new String(Files.readAllBytes(file.toPath()),
                    StandardCharsets.UTF_8);
            // Clear first so a crash while showing it cannot loop forever.
            file.delete();
            if (trace.length() > 12000) {
                trace = trace.substring(0, 12000) + "\n…(dipotong)";
            }
            logView.setText("=== Laporan error terakhir ===\n" + trace);
            TextView text = new TextView(this);
            text.setText(trace);
            text.setTextSize(11f);
            text.setTypeface(Typeface.MONOSPACE);
            text.setPadding(40, 24, 40, 24);
            ScrollView scroll = new ScrollView(this);
            scroll.addView(text);
            new AlertDialog.Builder(this)
                    .setTitle("Laporan error terakhir")
                    .setView(scroll)
                    .setPositiveButton("Tutup", null)
                    .show();
        } catch (Exception ignored) {
            // The reporter must never crash the launch it is reporting on.
        }
    }

    // ---- Persistence (SharedPreferences) ----

    private void restorePrefs() {
        String provider = prefs.getString("vision_provider", "roboflow");
        for (int i = 0; i < PROVIDER_VALUES.length; i++) {
            if (PROVIDER_VALUES[i].equals(provider)) {
                providerSpinner.setSelection(i);
                break;
            }
        }
        apiKeyInput.setText(prefs.getString("api_key", ""));
        geminiKeyInput.setText(prefs.getString("gemini_api_key", ""));
        civInput.setText(prefs.getString("civilization", "china"));
        for (Object[] feature : FEATURES) {
            String key = (String) feature[0];
            boolean def = (Boolean) feature[2];
            featureSwitches.get(key).setChecked(prefs.getBoolean(key, def));
        }
        barbLevelInput.setText(String.valueOf(prefs.getInt("barbarian_level", 1)));
        overlaySwitch.setChecked(prefs.getBoolean("overlay_enabled", false));
        String gather = prefs.getString("gather_resource_type", "any");
        for (int i = 0; i < GATHER_TYPES.length; i++) {
            if (GATHER_TYPES[i].equals(gather)) {
                gatherTypeSpinner.setSelection(i);
                break;
            }
        }
    }

    private void attachSaveListeners() {
        for (Switch sw : featureSwitches.values()) {
            sw.setOnCheckedChangeListener((buttonView, isChecked) -> savePrefs());
        }
        // Attached here (after restorePrefs) so restoring the saved state
        // does not trigger the permission flow.
        overlaySwitch.setOnCheckedChangeListener(
                (buttonView, isChecked) -> onOverlayToggle(isChecked));
        gatherTypeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                savePrefs();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        providerSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                savePrefs();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private String selectedProvider() {
        int pos = providerSpinner.getSelectedItemPosition();
        if (pos < 0 || pos >= PROVIDER_VALUES.length) return "roboflow";
        return PROVIDER_VALUES[pos];
    }

    private void savePrefs() {
        SharedPreferences.Editor editor = prefs.edit();
        editor.putString("vision_provider", selectedProvider());
        editor.putString("api_key", apiKeyInput.getText().toString().trim());
        editor.putString("gemini_api_key", geminiKeyInput.getText().toString().trim());
        String civ = civInput.getText().toString().trim();
        editor.putString("civilization", civ.isEmpty() ? "china" : civ);
        for (Map.Entry<String, Switch> e : featureSwitches.entrySet()) {
            editor.putBoolean(e.getKey(), e.getValue().isChecked());
        }
        editor.putInt("barbarian_level", parseBarbLevel());
        Object gather = gatherTypeSpinner.getSelectedItem();
        editor.putString("gather_resource_type", gather == null ? "any" : gather.toString());
        editor.apply();
    }

    private int parseBarbLevel() {
        try {
            int level = Integer.parseInt(barbLevelInput.getText().toString().trim());
            return Math.max(1, level);
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    // ---- Shizuku / bot control ----

    private void setStatus(String text) {
        statusView.setText("Status: " + text);
    }

    private void connectShizuku() {
        // Every Shizuku call except pingBinder() goes through
        // requireService() and throws IllegalStateException when the binder
        // is not (or no longer) received. With Shizuku stopped that must
        // only degrade the status text, never crash. The catch is Throwable,
        // not Exception: a missing Shizuku library class surfaces as
        // NoClassDefFoundError (an Error) the moment this code touches the
        // Shizuku class, and that must degrade the same way.
        try {
            if (!Shizuku.pingBinder()) {
                shizukuStatusView.setText("Shizuku: belum aktif");
                setStatus("Shizuku belum aktif. Buka aplikasi Shizuku dan aktifkan dulu (wireless debugging / ADB), lalu coba lagi.");
                return;
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                bindService();
            } else {
                Shizuku.requestPermission(0);
                shizukuStatusView.setText("Shizuku: menunggu izin…");
                setStatus("Menunggu izin Shizuku…");
            }
        } catch (Throwable e) {
            shizukuStatusView.setText("Shizuku: error");
            setStatus("Gagal menghubungi Shizuku: " + e.getMessage());
        }
    }

    // ---- Floating overlay ----

    private void onOverlayToggle(boolean enabled) {
        prefs.edit().putBoolean("overlay_enabled", enabled).apply();
        if (!enabled) {
            stopService(new Intent(this, OverlayService.class));
            overlayStatusView.setText("Overlay: nonaktif");
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            // Ask for the "display over other apps" permission; onResume
            // picks it up once granted.
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
            overlayStatusView.setText(
                    "Overlay: berikan izin \"Tampil di atas aplikasi lain\", lalu kembali ke sini.");
            return;
        }
        startOverlayService();
    }

    private void startOverlayService() {
        try {
            startForegroundService(new Intent(this, OverlayService.class));
            overlayStatusView.setText("Overlay: aktif");
        } catch (RuntimeException e) {
            // ForegroundServiceStartNotAllowedException and MIUI quirks
            // land here; the toggle stays on and the next onResume retries.
            overlayStatusView.setText("Overlay: gagal dimulai (" + e.getMessage() + ")");
        }
    }

    private void updateOverlayStatus() {
        if (overlayStatusView == null) return;
        if (!prefs.getBoolean("overlay_enabled", false)) {
            overlayStatusView.setText("Overlay: nonaktif");
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            overlayStatusView.setText(
                    "Overlay: izin belum diberikan — matikan lalu nyalakan lagi saklarnya untuk membuka pengaturan izin.");
            return;
        }
        if (!OverlayService.isRunning()) {
            startOverlayService();
        } else {
            overlayStatusView.setText("Overlay: aktif");
        }
    }

    private void bindService() {
        if (service != null) {
            setStatus("Sudah terhubung.");
            return;
        }
        try {
            // Args construction stays inside the try: merely loading the
            // Shizuku class can throw NoClassDefFoundError when a Shizuku
            // library class is missing, and that is an Error, not an
            // Exception, so the catch is Throwable.
            Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                    new ComponentName(getPackageName(), RoborokService.class.getName()))
                    .daemon(false).processNameSuffix("bot").debuggable(false).version(1);
            Shizuku.bindUserService(args, connection);
            setStatus("Menghubungkan ke proses Shizuku…");
        } catch (Throwable e) {
            shizukuStatusView.setText("Shizuku: error");
            setStatus("Gagal menghubungkan ke Shizuku: " + e.getMessage());
        }
    }

    private void startBot() {
        savePrefs();
        IRoborokService svc = service;
        if (svc == null) {
            setStatus("Belum terhubung ke Shizuku. Tekan \"Hubungkan Shizuku\" dulu.");
            return;
        }
        // The key that must be filled depends on the vision provider:
        // gemini needs only its own key; roboflow and hybrid need the
        // Roboflow key (hybrid uses Gemini only as a top-up).
        if ("gemini".equals(selectedProvider())) {
            String geminiKey = geminiKeyInput.getText().toString().trim();
            if (geminiKey.isEmpty()) {
                setStatus("Isi Gemini API key dulu (gratis dari Google AI Studio).");
                return;
            }
        } else {
            String key = apiKeyInput.getText().toString().trim();
            if (key.isEmpty() || key.equals("YOUR_API_KEY_HERE")) {
                setStatus("Isi Roboflow API key dulu.");
                return;
            }
        }
        String binaryPath = getApplicationInfo().nativeLibraryDir + "/libroborok.so";
        try {
            int result = svc.startBot(buildConfig(), binaryPath);
            if (result == 0) {
                setStatus("Bot dimulai. Buka Rise of Kingdoms, bot akan mengambil alih.");
            } else if (result == 1) {
                setStatus("Bot sudah berjalan.");
            } else {
                setStatus("Gagal memulai bot — lihat log.");
            }
        } catch (RemoteException | JSONException e) {
            setStatus("Gagal memulai bot — lihat log.");
        }
        refreshLog();
        scheduleLogRefresh();
    }

    private void scheduleLogRefresh() {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                refreshLog();
                boolean running = false;
                if (service != null) {
                    try {
                        running = service.isRunning();
                    } catch (RemoteException ignored) {
                    }
                }
                if (running) {
                    handler.postDelayed(this, 3000);
                }
            }
        }, 3000);
    }

    private void refreshLog() {
        try {
            if (service != null) {
                logView.setText(service.tailLog(6000));
            }
        } catch (Exception ignored) {
        }
    }

    // The config JSON is built by BotConfig from the persisted preferences,
    // so MainActivity and OverlayService emit identical config. startBot()
    // calls savePrefs() first, so the current UI state is already persisted.
    private String buildConfig() throws JSONException {
        return BotConfig.build(prefs);
    }
}
