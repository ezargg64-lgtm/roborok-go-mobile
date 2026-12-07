package id.ezar.roborok;

import android.app.Activity;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private EditText apiKeyInput;
    private EditText civInput;
    private TextView statusView;
    private TextView logView;
    private IRoborokService service;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = IRoborokService.Stub.asInterface(binder);
            setStatus("Terhubung ke proses Shizuku. Siap jalan.");
            refreshLog();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            setStatus("Proses Shizuku terputus.");
        }
    };

    private final Shizuku.OnRequestPermissionResultListener permissionListener =
            (requestCode, grantResult) -> {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    bindService();
                } else {
                    setStatus("Izin Shizuku ditolak.");
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(40, 48, 40, 32);

        TextView title = new TextView(this);
        title.setText("RoboRok — Rise of Kingdoms Bot");
        title.setTextSize(20f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Butuh: aplikasi Shizuku terpasang & aktif, lalu izin diberikan ke RoboRok.");
        subtitle.setTextSize(13f);
        root.addView(subtitle);

        apiKeyInput = new EditText(this);
        apiKeyInput.setHint("Roboflow API key");
        apiKeyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        root.addView(apiKeyInput);

        civInput = new EditText(this);
        civInput.setHint("Peradaban (cth: china)");
        civInput.setText("china");
        civInput.setInputType(InputType.TYPE_CLASS_TEXT);
        root.addView(civInput);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_HORIZONTAL);

        Button connectBtn = new Button(this);
        connectBtn.setText("Hubungkan Shizuku");
        connectBtn.setOnClickListener(v -> connectShizuku());
        btnRow.addView(connectBtn);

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
        ScrollView scroll = new ScrollView(this);
        scroll.addView(logView);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        Shizuku.addRequestPermissionResultListener(permissionListener);
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener);
        super.onDestroy();
    }

    private void setStatus(String text) {
        statusView.setText("Status: " + text);
    }

    private void connectShizuku() {
        if (!Shizuku.pingBinder()) {
            setStatus("Shizuku belum aktif. Buka aplikasi Shizuku dan aktifkan dulu (wireless debugging / ADB), lalu coba lagi.");
            return;
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            bindService();
        } else {
            Shizuku.requestPermission(0);
            setStatus("Menunggu izin Shizuku…");
        }
    }

    private void bindService() {
        if (service != null) {
            setStatus("Sudah terhubung.");
            return;
        }
        Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new ComponentName(getPackageName(), RoborokService.class.getName()))
                .daemon(false).processNameSuffix("bot").debuggable(false).version(1);
        Shizuku.bindUserService(args, connection);
        setStatus("Menghubungkan ke proses Shizuku…");
    }

    private void startBot() {
        IRoborokService svc = service;
        if (svc == null) {
            setStatus("Belum terhubung ke Shizuku. Tekan \"Hubungkan Shizuku\" dulu.");
            return;
        }
        String key = apiKeyInput.getText().toString().trim();
        if (key.isEmpty() || key.equals("YOUR_API_KEY_HERE")) {
            setStatus("Isi Roboflow API key dulu.");
            return;
        }
        String civ = civInput.getText().toString().trim();
        if (civ.isEmpty()) civ = "china";
        String binaryPath = getApplicationInfo().nativeLibraryDir + "/libroborok.so";
        try {
            int result = svc.startBot(buildConfig(key, civ), binaryPath);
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

    private String buildConfig(String apiKey, String civilization) throws JSONException {
        JSONObject buildingLevels = new JSONObject();
        for (String b : new String[]{
                "city_hall", "barracks", "archery_range", "stable", "siege_workshop", "academy"
        }) buildingLevels.put(b, 25);
        JSONObject troopLevels = new JSONObject();
        for (String t : new String[]{"infantry", "archers", "cavalry", "siege"})
            troopLevels.put(t, 0);

        JSONObject root = new JSONObject();
        root.put("global", new JSONObject()
                .put("roboflow_api_key", apiKey)
                .put("roboflow_tutorial_model_id", "rok_tutorial/1")
                .put("roboflow_gameplay_model_id", "rok_gameplay/1")
                .put("refresh_interval_ms", 1000)
                .put("report_endpoint", "http://localhost:3000/api/stats")
                .put("reporting_interval_s", 300));
        root.put("instances", new JSONObject()
                .put("phone", new JSONObject()
                        .put("device_id", "local")
                        .put("preferred_civilization", civilization)
                        .put("claim_quests", true)
                        .put("claim_only_main_quest", false)
                        .put("enable_scout_micromanagement", true)
                        .put("collect_resources", true)
                        .put("gather_resources", true)
                        .put("farm_barbarians", true)
                        .put("enable_captcha_guard", true)
                        // Detection-blocked in the core for now; keep off.
                        .put("produce_materials", false)
                        .put("buy_mystery_merchant", false)));
        root.put("gameplay", new JSONObject()
                .put("adb_path", "local")
                .put("barbarian_level", 1)
                .put("gather_resource_type", "any")
                .put("startup_tasks", new JSONArray(new String[]{"clear_trees", "recruit_second_builder"}))
                .put("max_city_hall_level", 25)
                .put("preferred_alliance", "")
                .put("join_random_alliance", true)
                .put("research_path", new JSONArray(new String[]{
                        "agriculture", "military_science", "iron_working", "mathematics"}))
                .put("building_levels", buildingLevels)
                .put("troop_levels", troopLevels));
        return root.toString();
    }
}
