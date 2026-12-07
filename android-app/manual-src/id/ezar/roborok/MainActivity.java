package id.ezar.roborok;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONException;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

public class MainActivity extends Activity {

    private static final String PREFS_NAME = "roborok_prefs";
    private static final String[] GATHER_TYPES = {"any", "food", "wood", "stone", "gold"};

    // Vision providers from the Go core's GlobalConfig (vision_provider):
    // short segment labels next to the config values they map to.
    private static final String[] PROVIDER_VALUES = {"roboflow", "gemini", "hybrid"};
    private static final String[] PROVIDER_SEGMENT_LABELS = {"Roboflow", "Gemini", "Hybrid"};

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
            {"upgrade_buildings_enabled", "Upgrade bangunan otomatis", false},
            {"enable_captcha_guard", "Penjaga captcha (jeda otomatis)", true},
    };

    private SharedPreferences prefs;
    private int providerIndex = 0;
    private final TextView[] providerSegments = new TextView[PROVIDER_VALUES.length];
    private EditText apiKeyInput;
    private EditText geminiKeyInput;
    private EditText civInput;
    private int barbLevel = 1;
    private TextView barbLevelView;
    private Spinner gatherTypeSpinner;
    private final Map<String, Switch> featureSwitches = new LinkedHashMap<>();
    private LinearLayout pillView;
    private GradientDrawable pillDotBg;
    private TextView shizukuStatusView;
    private TextView overlayStatusView;
    private Switch overlaySwitch;
    private TextView statusView;
    private TextView logView;
    private BotConnection botConnection;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // BotConnection owns the binder, the permission flow and the single
    // user-service binding; this screen only renders its state. The
    // overlay panel renders the same state, so the two can never diverge.
    private final BotConnection.Listener connectionListener = state -> {
        renderConnectionState();
        if (state == BotConnection.State.READY) {
            setStatus("Terhubung ke proses Shizuku. Siap jalan.");
            refreshLog();
        } else if (state == BotConnection.State.BINDER_NO_PERMISSION
                && botConnection.isPermissionDenied()) {
            setStatus("Izin Shizuku ditolak.");
        }
    };

    private void renderConnectionState() {
        switch (botConnection.getState()) {
            case READY:
                shizukuStatusView.setText("Shizuku: terhubung");
                stylePill(Ui.SUCCESS_CONTAINER, Ui.ON_SUCCESS_CONTAINER, Ui.SUCCESS);
                break;
            case NO_BINDER:
                shizukuStatusView.setText("Shizuku: belum aktif");
                stylePill(Ui.CARD_HIGHEST, Ui.TEXT_VAR, Ui.ERROR);
                break;
            case BINDER_NO_PERMISSION:
                // Short state labels only: the pill lives on its own row
                // now, and the "what to do next" guidance stays in the
                // Koneksi subtitle and the Bot status line below.
                shizukuStatusView.setText(botConnection.isPermissionDenied()
                        ? "Shizuku: izin ditolak"
                        : botConnection.isConnecting()
                        ? "Shizuku: menghubungkan…"
                        : "Shizuku: aktif");
                stylePill(Ui.WARNING_CONTAINER, Ui.ON_WARNING_CONTAINER, Ui.WARNING);
                break;
        }
    }

    private void stylePill(int bg, int textColor, int dotColor) {
        if (pillView == null) return;
        pillView.setBackground(Ui.pillBg(this, bg));
        shizukuStatusView.setTextColor(textColor);
        if (pillDotBg != null) pillDotBg.setColor(dotColor);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(24));
        root.setBackgroundColor(Ui.BG);

        // ---- Header: icon tile + title, status pill on its own row ----
        // The pill used to sit beside the title in one horizontal row,
        // where its wrap-content width was unbounded: the long state text
        // ("Shizuku: aktif — tekan Hubungkan Shizuku") pushed the pill
        // past the right edge of a 360dp screen and clipped. Stacked on
        // its own row, left-aligned, the pill gets the full content
        // width and the short state texts always fit.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tile = new TextView(this);
        tile.setText("R");
        tile.setGravity(Gravity.CENTER);
        tile.setTextSize(20f);
        tile.setTypeface(Ui.headingFont(this));
        tile.setTextColor(Ui.ON_PRIMARY_CONTAINER);
        GradientDrawable tileBg = new GradientDrawable();
        tileBg.setShape(GradientDrawable.RECTANGLE);
        tileBg.setColor(Ui.PRIMARY_CONTAINER);
        tileBg.setCornerRadius(dp(12));
        tile.setBackground(tileBg);
        headerRow.addView(tile, new LinearLayout.LayoutParams(dp(40), dp(40)));

        TextView title = new TextView(this);
        title.setText("RoboRok");
        title.setTextSize(24f);
        title.setTypeface(Ui.headingFont(this));
        title.setTextColor(Ui.TEXT);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        titleLp.leftMargin = dp(10);
        headerRow.addView(title, titleLp);
        header.addView(headerRow);

        pillView = new LinearLayout(this);
        pillView.setOrientation(LinearLayout.HORIZONTAL);
        pillView.setGravity(Gravity.CENTER_VERTICAL);
        pillView.setPadding(dp(12), dp(6), dp(12), dp(6));
        pillView.setBackground(Ui.pillBg(this, Ui.CARD_HIGHEST));
        pillDotBg = Ui.circleBg(Ui.ERROR);
        View pillDot = new View(this);
        pillDot.setBackground(pillDotBg);
        pillView.addView(pillDot, new LinearLayout.LayoutParams(dp(8), dp(8)));
        shizukuStatusView = new TextView(this);
        shizukuStatusView.setText("Shizuku: belum aktif");
        shizukuStatusView.setTextSize(12f);
        shizukuStatusView.setTypeface(Ui.bodySemiFont(this));
        shizukuStatusView.setTextColor(Ui.TEXT_VAR);
        shizukuStatusView.setSingleLine(true);
        shizukuStatusView.setEllipsize(TextUtils.TruncateAt.END);
        shizukuStatusView.setMaxWidth(dp(296));
        LinearLayout.LayoutParams pillTextLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        pillTextLp.leftMargin = dp(6);
        pillView.addView(shizukuStatusView, pillTextLp);
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        pillLp.topMargin = dp(10);
        header.addView(pillView, pillLp);
        root.addView(header);

        // ---- Koneksi ----
        LinearLayout koneksi = card();
        koneksi.addView(cardTitle("Koneksi"));
        TextView subtitle = bodyText(
                "Butuh: aplikasi Shizuku terpasang & aktif, lalu izin diberikan ke RoboRok.",
                13f, Ui.TEXT_VAR);
        subtitle.setPadding(0, 0, 0, dp(12));
        koneksi.addView(subtitle);

        Button connectBtn = new Button(this);
        connectBtn.setText("Hubungkan Shizuku");
        Ui.stylePillButton(this, connectBtn, Ui.PRIMARY_CONTAINER, Ui.ON_PRIMARY_CONTAINER);
        connectBtn.setTextSize(14f);
        connectBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
        connectBtn.setOnClickListener(v -> connectShizuku());
        koneksi.addView(connectBtn, matchWrap());

        LinearLayout overlayRow = new LinearLayout(this);
        overlayRow.setOrientation(LinearLayout.HORIZONTAL);
        overlayRow.setGravity(Gravity.CENTER_VERTICAL);
        overlayRow.setPadding(0, dp(8), 0, dp(8));
        LinearLayout.LayoutParams overlayRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        overlayRowLp.topMargin = dp(12);
        TextView overlayLabel = bodyText("Ikon mengambang (overlay)", 14f, Ui.TEXT);
        overlayRow.addView(overlayLabel, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        overlaySwitch = new Switch(this);
        Ui.styleSwitch(overlaySwitch);
        overlayRow.addView(overlaySwitch);
        koneksi.addView(overlayRow, overlayRowLp);

        overlayStatusView = bodyText("Overlay: nonaktif", 12f, Ui.TEXT_VAR);
        overlayStatusView.setPadding(0, dp(4), 0, 0);
        koneksi.addView(overlayStatusView);
        root.addView(koneksi);

        // ---- Vision ----
        LinearLayout vision = card();
        vision.addView(cardTitle("Vision"));

        LinearLayout segTrack = new LinearLayout(this);
        segTrack.setOrientation(LinearLayout.HORIZONTAL);
        segTrack.setBackground(Ui.segmentTrackBg(this));
        segTrack.setPadding(dp(4), dp(4), dp(4), dp(4));
        for (int i = 0; i < PROVIDER_SEGMENT_LABELS.length; i++) {
            final int idx = i;
            TextView seg = new TextView(this);
            seg.setText(PROVIDER_SEGMENT_LABELS[i]);
            seg.setGravity(Gravity.CENTER);
            seg.setTextSize(12f);
            seg.setTypeface(Ui.bodySemiFont(this));
            seg.setPadding(0, dp(8), 0, dp(8));
            seg.setOnClickListener(v -> {
                providerIndex = idx;
                styleSegments();
                savePrefs();
            });
            providerSegments[i] = seg;
            segTrack.addView(seg, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        vision.addView(segTrack);
        styleSegments();

        vision.addView(fieldLabel("Roboflow API key"));
        apiKeyInput = styledEditText(true);
        apiKeyInput.setHint("Roboflow API key");
        apiKeyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        vision.addView(apiKeyInput);

        vision.addView(fieldLabel("Gemini API key"));
        geminiKeyInput = styledEditText(true);
        geminiKeyInput.setHint("Gemini API key (gratis dari Google AI Studio)");
        geminiKeyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        vision.addView(geminiKeyInput);

        vision.addView(fieldLabel("Peradaban"));
        civInput = styledEditText(false);
        civInput.setHint("Peradaban (cth: china)");
        civInput.setInputType(InputType.TYPE_CLASS_TEXT);
        vision.addView(civInput);
        root.addView(vision);

        // ---- Fitur ----
        LinearLayout fitur = card();
        fitur.addView(cardTitle("Fitur"));
        boolean firstRow = true;
        for (Object[] feature : FEATURES) {
            if (!firstRow) fitur.addView(divider());
            firstRow = false;
            String key = (String) feature[0];
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));
            row.setMinimumHeight(dp(48));
            TextView label = bodyText((String) feature[1], 14f, Ui.TEXT);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            Switch sw = new Switch(this);
            Ui.styleSwitch(sw);
            featureSwitches.put(key, sw);
            row.addView(sw);
            fitur.addView(row);
        }
        root.addView(fitur);

        // ---- Pengaturan ----
        LinearLayout pengaturan = card();
        pengaturan.addView(cardTitle("Pengaturan"));

        LinearLayout barbRow = new LinearLayout(this);
        barbRow.setOrientation(LinearLayout.HORIZONTAL);
        barbRow.setGravity(Gravity.CENTER_VERTICAL);
        barbRow.setPadding(0, dp(6), 0, dp(6));
        TextView barbLabel = bodyText("Level barbarian", 14f, Ui.TEXT);
        barbRow.addView(barbLabel, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout stepper = new LinearLayout(this);
        stepper.setOrientation(LinearLayout.HORIZONTAL);
        stepper.setGravity(Gravity.CENTER_VERTICAL);
        stepper.setBackground(Ui.inputBg(this));
        stepper.setPadding(dp(4), dp(4), dp(4), dp(4));
        Button decBtn = stepButton("−");
        decBtn.setOnClickListener(v -> {
            if (barbLevel > 1) {
                barbLevel--;
                barbLevelView.setText(String.valueOf(barbLevel));
                savePrefs();
            }
        });
        stepper.addView(decBtn);
        barbLevelView = new TextView(this);
        barbLevelView.setText("1");
        barbLevelView.setGravity(Gravity.CENTER);
        barbLevelView.setTextSize(14f);
        barbLevelView.setTypeface(Ui.bodySemiFont(this));
        barbLevelView.setTextColor(Ui.TEXT);
        barbLevelView.setMinWidth(dp(40));
        stepper.addView(barbLevelView);
        Button incBtn = stepButton("+");
        incBtn.setOnClickListener(v -> {
            if (barbLevel < 99) {
                barbLevel++;
                barbLevelView.setText(String.valueOf(barbLevel));
                savePrefs();
            }
        });
        stepper.addView(incBtn);
        barbRow.addView(stepper);
        pengaturan.addView(barbRow);

        LinearLayout gatherRow = new LinearLayout(this);
        gatherRow.setOrientation(LinearLayout.HORIZONTAL);
        gatherRow.setGravity(Gravity.CENTER_VERTICAL);
        gatherRow.setPadding(0, dp(6), 0, dp(6));
        LinearLayout.LayoutParams gatherRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        gatherRowLp.topMargin = dp(12);
        TextView gatherLabel = bodyText("Jenis resource gathering", 14f, Ui.TEXT);
        gatherRow.addView(gatherLabel, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout spinnerBox = new LinearLayout(this);
        spinnerBox.setOrientation(LinearLayout.HORIZONTAL);
        spinnerBox.setGravity(Gravity.CENTER_VERTICAL);
        spinnerBox.setBackground(Ui.inputBg(this));
        spinnerBox.setPadding(dp(12), dp(4), dp(10), dp(4));
        gatherTypeSpinner = new Spinner(this);
        gatherTypeSpinner.setBackground(null);
        ArrayAdapter<String> gatherAdapter = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, GATHER_TYPES) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView v = (TextView) super.getView(position, convertView, parent);
                v.setTextColor(Ui.TEXT);
                v.setTypeface(Ui.bodyFont(MainActivity.this));
                v.setTextSize(14f);
                return v;
            }

            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView v = (TextView) super.getDropDownView(position, convertView, parent);
                v.setTextColor(Ui.TEXT);
                v.setTypeface(Ui.bodyFont(MainActivity.this));
                v.setTextSize(14f);
                v.setBackgroundColor(Ui.CARD_HIGH);
                v.setPadding(dp(16), dp(12), dp(16), dp(12));
                return v;
            }
        };
        gatherAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        gatherTypeSpinner.setAdapter(gatherAdapter);
        gatherTypeSpinner.setPopupBackgroundDrawable(new ColorDrawable(Ui.CARD_HIGH));
        spinnerBox.addView(gatherTypeSpinner, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView chevron = new TextView(this);
        chevron.setText("▾");
        chevron.setTextSize(12f);
        chevron.setTextColor(Ui.TEXT_VAR);
        spinnerBox.addView(chevron);
        gatherRow.addView(spinnerBox);
        pengaturan.addView(gatherRow, gatherRowLp);
        root.addView(pengaturan);

        // ---- Bot ----
        LinearLayout bot = card();
        bot.addView(cardTitle("Bot"));
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        Button startBtn = new Button(this);
        startBtn.setText("Mulai Bot");
        Ui.stylePillButton(this, startBtn, Ui.PRIMARY, Ui.ON_PRIMARY);
        startBtn.setTextSize(15f);
        startBtn.setPadding(dp(16), dp(14), dp(16), dp(14));
        startBtn.setOnClickListener(v -> startBot());
        btnRow.addView(startBtn, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button stopBtn = new Button(this);
        stopBtn.setText("Stop");
        Ui.stylePillButton(this, stopBtn, Ui.ERROR_CONTAINER, Ui.ON_ERROR_CONTAINER);
        stopBtn.setTextSize(15f);
        stopBtn.setPadding(dp(16), dp(14), dp(16), dp(14));
        stopBtn.setOnClickListener(v -> {
            botConnection.stopBot();
            setStatus("Bot dihentikan.");
            refreshLog();
        });
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        stopLp.leftMargin = dp(12);
        btnRow.addView(stopBtn, stopLp);
        bot.addView(btnRow);

        statusView = bodyText("Status: belum terhubung.", 14f, Ui.TEXT);
        statusView.setPadding(0, dp(12), 0, dp(12));
        // Opaque background in the card's own color, so every repaint
        // fully erases the previous glyphs instead of drawing over them.
        statusView.setBackgroundColor(Ui.CARD);
        bot.addView(statusView);

        LinearLayout logPanel = new LinearLayout(this);
        logPanel.setOrientation(LinearLayout.VERTICAL);
        logPanel.setBackground(Ui.insetBg(this));
        logPanel.setPadding(dp(12), dp(12), dp(12), dp(12));
        TextView logTitle = bodyText("Log aktivitas", 12f, Ui.TEXT_VAR);
        logTitle.setTypeface(Ui.bodySemiFont(this));
        logTitle.setPadding(0, 0, 0, dp(6));
        logPanel.addView(logTitle);
        logView = new TextView(this);
        logView.setTextSize(11f);
        logView.setTypeface(Ui.monoFont(this));
        logView.setTextColor(Ui.TEXT_VAR);
        logView.setBackgroundColor(Ui.BG);
        ScrollView logScroll = new ScrollView(this);
        logScroll.addView(logView);
        logPanel.addView(logScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(220)));
        bot.addView(logPanel);
        root.addView(bot);

        ScrollView pageScroll = new ScrollView(this);
        pageScroll.setBackgroundColor(Ui.BG);
        pageScroll.addView(root);
        setContentView(pageScroll);

        restorePrefs();
        attachSaveListeners();
        botConnection = BotConnection.get(this);
        botConnection.addListener(connectionListener);
        renderConnectionState();
        showStoredCrashReport();
    }

    // ---- Stitch layout helpers ----

    private int dp(int value) {
        return Ui.dp(this, value);
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.cardBg(this));
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }

    private TextView cardTitle(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(16f);
        t.setTypeface(Ui.bodySemiFont(this));
        t.setTextColor(Ui.TEXT);
        t.setPadding(0, 0, 0, dp(12));
        return t;
    }

    private TextView bodyText(String text, float sizeSp, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sizeSp);
        t.setTypeface(Ui.bodyFont(this));
        t.setTextColor(color);
        return t;
    }

    private TextView fieldLabel(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12f);
        t.setTypeface(Ui.bodySemiFont(this));
        t.setTextColor(Ui.TEXT_VAR);
        t.setPadding(0, dp(14), 0, dp(4));
        return t;
    }

    private EditText styledEditText(boolean mono) {
        EditText e = new EditText(this);
        e.setBackground(Ui.inputBg(this));
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.TEXT_VAR);
        e.setTextSize(14f);
        e.setTypeface(mono ? Ui.monoFont(this) : Ui.bodyFont(this));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        return e;
    }

    private Button stepButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(16f);
        b.setTextColor(Ui.TEXT);
        b.setTypeface(Ui.bodySemiFont(this));
        b.setAllCaps(false);
        b.setBackground(Ui.circleBg(Ui.CARD_HIGHEST));
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        return b;
    }

    private View divider() {
        View d = new View(this);
        d.setBackgroundColor(Ui.DIVIDER);
        d.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return d;
    }

    private void styleSegments() {
        for (int i = 0; i < providerSegments.length; i++) {
            TextView seg = providerSegments[i];
            if (seg == null) continue;
            if (i == providerIndex) {
                seg.setBackground(Ui.pillBg(this, Ui.PRIMARY_CONTAINER));
                seg.setTextColor(Ui.ON_PRIMARY_CONTAINER);
            } else {
                seg.setBackground(null);
                seg.setTextColor(Ui.TEXT_VAR);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateOverlayStatus();
        // Re-read the shared connection state every time the screen comes
        // back, so the status catches up if Shizuku started while away.
        botConnection.refresh();
        renderConnectionState();
    }

    @Override
    protected void onPause() {
        savePrefs();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (botConnection != null) {
            botConnection.removeListener(connectionListener);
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
            text.setTypeface(Ui.monoFont(this));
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
        providerIndex = 0;
        for (int i = 0; i < PROVIDER_VALUES.length; i++) {
            if (PROVIDER_VALUES[i].equals(provider)) {
                providerIndex = i;
                break;
            }
        }
        styleSegments();
        apiKeyInput.setText(prefs.getString("api_key", ""));
        geminiKeyInput.setText(prefs.getString("gemini_api_key", ""));
        civInput.setText(prefs.getString("civilization", "china"));
        for (Object[] feature : FEATURES) {
            String key = (String) feature[0];
            boolean def = (Boolean) feature[2];
            featureSwitches.get(key).setChecked(prefs.getBoolean(key, def));
        }
        barbLevel = Math.max(1, prefs.getInt("barbarian_level", 1));
        barbLevelView.setText(String.valueOf(barbLevel));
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
    }

    private String selectedProvider() {
        if (providerIndex < 0 || providerIndex >= PROVIDER_VALUES.length) return "roboflow";
        return PROVIDER_VALUES[providerIndex];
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
        editor.putInt("barbarian_level", Math.max(1, barbLevel));
        Object gather = gatherTypeSpinner.getSelectedItem();
        editor.putString("gather_resource_type", gather == null ? "any" : gather.toString());
        editor.apply();
    }

    // ---- Shizuku / bot control ----

    // The Bot status line has exactly one writer: setStatus(). Callers
    // (click handlers, the BotConnection listener) only stage the next
    // text here; the staged value is applied once, posted to the view's
    // own queue, so a burst of state changes collapses into a single
    // repaint instead of successive setText calls drawing over each
    // other (the "Belum terhubung.ke Shizuku" glyph collision).
    private String pendingStatusText;
    private final Runnable statusWriter = () -> {
        if (statusView != null && pendingStatusText != null) {
            statusView.setText(pendingStatusText);
        }
    };

    private void setStatus(String text) {
        String full = "Status: " + text;
        if (full.equals(pendingStatusText)) return;
        pendingStatusText = full;
        if (statusView != null) {
            statusView.removeCallbacks(statusWriter);
            statusView.post(statusWriter);
        }
    }

    private void connectShizuku() {
        // The whole sequence (binder check, permission request, bind)
        // lives in BotConnection, shared with the overlay panel. The state
        // listener re-renders the status text as it progresses; here we
        // only translate the immediate outcome into the detail line. The
        // header pill is written solely by renderConnectionState() so the
        // two can never fight over it.
        switch (botConnection.connect()) {
            case READY:
                setStatus("Sudah terhubung.");
                break;
            case NO_BINDER:
                setStatus("Shizuku belum aktif. Buka aplikasi Shizuku dan aktifkan dulu (wireless debugging / ADB), lalu coba lagi.");
                break;
            case PERMISSION_REQUESTED:
                setStatus("Menunggu izin Shizuku…");
                break;
            case CONNECTING:
                setStatus("Menghubungkan ke proses Shizuku…");
                break;
            case ERROR:
                setStatus("Gagal menghubungi Shizuku: " + botConnection.getLastErrorMessage());
                break;
        }
        renderConnectionState();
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

    private void startBot() {
        savePrefs();
        if (!botConnection.isReady()) {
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
        try {
            int result = botConnection.startBot(buildConfig());
            if (result == 0) {
                setStatus("Bot dimulai. Buka Rise of Kingdoms, bot akan mengambil alih.");
            } else if (result == 1) {
                setStatus("Bot sudah berjalan.");
            } else {
                setStatus("Gagal memulai bot — lihat log.");
            }
        } catch (JSONException e) {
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
                if (botConnection.isRunning()) {
                    handler.postDelayed(this, 3000);
                }
            }
        }, 3000);
    }

    private void refreshLog() {
        String log = botConnection.tailLog(6000);
        if (log != null) {
            logView.setText(log);
        }
    }

    // The config JSON is built by BotConfig from the persisted preferences,
    // so MainActivity and OverlayService emit identical config. startBot()
    // calls savePrefs() first, so the current UI state is already persisted.
    private String buildConfig() throws JSONException {
        return BotConfig.build(prefs);
    }
}
