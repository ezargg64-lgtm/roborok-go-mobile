package id.ezar.roborok;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONException;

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
public class OverlayService extends Service {

    private static final String CHANNEL_ID = "roborok_overlay";
    private static final int NOTIF_ID = 1;
    private static final float IDLE_ALPHA = 0.75f;

    private static volatile boolean running;

    public static boolean isRunning() {
        return running;
    }

    private WindowManager windowManager;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextView iconView;
    private WindowManager.LayoutParams iconParams;
    private int iconSizePx;

    private LinearLayout panelView;
    private WindowManager.LayoutParams panelParams;
    private GradientDrawable panelStatusDotBg;
    private TextView panelStatusView;
    private TextView panelLogView;
    private ScrollView panelLogScroll;
    private LinearLayout.LayoutParams panelLogLp;
    private LinearLayout panelConnectRow;
    private LinearLayout panelActionRow;
    private Button panelConnectBtn;
    private Button panelStartBtn;
    private Button panelStopBtn;
    private boolean panelVisible;
    private boolean viewsAttached;

    private BotConnection botConnection;

    // BotConnection notifies on the main thread; the panel just re-renders.
    private final BotConnection.Listener connectionListener = state -> refreshPanel();

    private final Runnable logRefresher = new Runnable() {
        @Override
        public void run() {
            if (panelVisible) {
                refreshPanel();
                handler.postDelayed(this, 3000);
            }
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        prefs = getSharedPreferences(BotConfig.PREFS_NAME, MODE_PRIVATE);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);

        if (!startForegroundWithNotification()) {
            running = false;
            stopSelf();
            return;
        }
        // Build and attach exactly once per service instance. The panel
        // and icon are constructed a single time here; expanding and
        // collapsing the panel later only toggles its visibility, and
        // nothing ever re-adds views or children (a second addView of
        // the same view would throw anyway — the guards below make the
        // invariant structural rather than incidental).
        if (iconView == null) buildIcon();
        if (panelView == null) buildPanel();
        try {
            windowManager.addView(iconView, iconParams);
            windowManager.addView(panelView, panelParams);
            viewsAttached = true;
        } catch (Exception e) {
            // Overlay permission revoked while running, etc.
            stopSelf();
            return;
        }
        botConnection = BotConnection.get(this);
        botConnection.addListener(connectionListener);
        refreshPanel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacks(logRefresher);
        if (botConnection != null) {
            // Only detach this panel as an observer. The binding itself is
            // shared process-wide and stays up for MainActivity.
            botConnection.removeListener(connectionListener);
        }
        if (windowManager != null && viewsAttached) {
            try {
                if (iconView != null) windowManager.removeView(iconView);
            } catch (Exception ignored) {
            }
            try {
                if (panelView != null) windowManager.removeView(panelView);
            } catch (Exception ignored) {
            }
            viewsAttached = false;
        }
        super.onDestroy();
    }

    // ---- Foreground notification ----

    private boolean startForegroundWithNotification() {
        try {
            return startForegroundWithNotificationInner();
        } catch (Exception e) {
            // Missing FGS permission/type on some OEM builds, a denied
            // notification channel, etc. The service stops instead of
            // crashing the app process.
            return false;
        }
    }

    private boolean startForegroundWithNotificationInner() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "RoboRok Overlay", NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(channel);

        Intent openApp = new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this, 0, openApp,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("RoboRok")
                .setContentText("Ikon mengambang aktif — ketuk ikon R untuk kontrol bot.")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, notification);
        }
        return true;
    }

    // ---- Views ----

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void buildIcon() {
        iconSizePx = dp(56);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Ui.PRIMARY_CONTAINER);
        bg.setStroke(dp(1), Ui.PRIMARY);

        iconView = new TextView(this);
        iconView.setText("R");
        iconView.setTextSize(24f);
        iconView.setTypeface(Ui.headingFont(this));
        iconView.setTextColor(Ui.ON_PRIMARY_CONTAINER);
        iconView.setGravity(Gravity.CENTER);
        iconView.setBackground(bg);
        iconView.setAlpha(IDLE_ALPHA);

        iconParams = new WindowManager.LayoutParams(
                iconSizePx, iconSizePx,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        iconParams.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        iconParams.x = prefs.getInt("overlay_x", dm.widthPixels - iconSizePx);
        iconParams.y = prefs.getInt("overlay_y", dm.heightPixels / 3);

        iconView.setOnTouchListener(new IconTouchListener());
    }

    private void buildPanel() {
        // Fully opaque card color. The panel used to be 0xF2 (95%)
        // translucent, which let the visually near-identical MainActivity
        // underneath (Mulai Bot / Stop pills, its Status line, its log
        // panel) bleed through at offset positions — the "ghosted,
        // duplicated" rendering in the owner's screen recording. An
        // opaque surface makes that class of artifact impossible.
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(20));
        bg.setColor(Ui.CARD);
        bg.setStroke(dp(1), Ui.OUTLINE_VAR);

        panelView = new LinearLayout(this);
        panelView.setOrientation(LinearLayout.VERTICAL);
        panelView.setPadding(dp(16), dp(16), dp(16), dp(16));
        panelView.setBackground(bg);
        panelView.setVisibility(View.GONE);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("RoboRok");
        title.setTextSize(16f);
        title.setTypeface(Ui.headingFont(this));
        title.setTextColor(Ui.TEXT);
        header.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button closeBtn = new Button(this);
        closeBtn.setText("✕");
        closeBtn.setTextSize(13f);
        closeBtn.setTextColor(Ui.TEXT);
        closeBtn.setAllCaps(false);
        closeBtn.setBackground(Ui.circleBg(Ui.CARD_HIGHEST));
        closeBtn.setPadding(0, 0, 0, 0);
        closeBtn.setMinWidth(0);
        closeBtn.setMinimumWidth(0);
        closeBtn.setOnClickListener(v -> setPanelVisible(false));
        header.addView(closeBtn, new LinearLayout.LayoutParams(dp(30), dp(30)));
        panelView.addView(header);

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(0, dp(12), 0, dp(12));
        panelStatusDotBg = Ui.circleBg(Ui.ERROR);
        View statusDot = new View(this);
        statusDot.setBackground(panelStatusDotBg);
        statusRow.addView(statusDot, new LinearLayout.LayoutParams(dp(10), dp(10)));
        panelStatusView = new TextView(this);
        panelStatusView.setTextSize(13f);
        panelStatusView.setTypeface(Ui.bodyFont(this));
        panelStatusView.setTextColor(Ui.TEXT_VAR);
        panelStatusView.setBackgroundColor(Ui.CARD);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        statusLp.leftMargin = dp(8);
        statusRow.addView(panelStatusView, statusLp);
        panelView.addView(statusRow);

        // One action per row, full width: the old single row of four
        // weight-shared buttons squeezed "Buka Aplikasi" into ~92dp on
        // a 360dp screen, where its label wrapped and the row's height
        // lurched between states. Rows now swap as whole units per
        // connection state (see refreshPanel).
        panelConnectRow = new LinearLayout(this);
        panelConnectRow.setOrientation(LinearLayout.HORIZONTAL);
        panelConnectBtn = pillButton("HUBUNGKAN", Ui.PRIMARY, Ui.ON_PRIMARY);
        panelConnectBtn.setOnClickListener(v -> connectFromPanel());
        panelConnectRow.addView(panelConnectBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        panelView.addView(panelConnectRow);

        panelActionRow = new LinearLayout(this);
        panelActionRow.setOrientation(LinearLayout.HORIZONTAL);
        panelStartBtn = pillButton("Mulai", Ui.PRIMARY_CONTAINER, Ui.ON_PRIMARY_CONTAINER);
        panelStartBtn.setOnClickListener(v -> startBotFromPanel());
        panelActionRow.addView(panelStartBtn, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        panelStopBtn = pillButton("Stop", Ui.ERROR_CONTAINER, Ui.ON_ERROR_CONTAINER);
        panelStopBtn.setOnClickListener(v -> stopBotFromPanel());
        panelActionRow.addView(panelStopBtn, rowButtonLp());
        panelView.addView(panelActionRow);

        Button openBtn = pillButton("Buka Aplikasi", Ui.CARD_HIGHEST, Ui.TEXT);
        openBtn.setOnClickListener(v -> {
            Intent intent = new Intent(this, MainActivity.class)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            setPanelVisible(false);
        });
        LinearLayout.LayoutParams openLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        openLp.topMargin = dp(8);
        panelView.addView(openBtn, openLp);

        LinearLayout logPanel = new LinearLayout(this);
        logPanel.setOrientation(LinearLayout.VERTICAL);
        logPanel.setBackground(Ui.insetBg(this));
        logPanel.setPadding(dp(8), dp(8), dp(8), dp(8));
        panelLogView = new TextView(this);
        panelLogView.setTextSize(10f);
        panelLogView.setTypeface(Ui.monoFont(this));
        panelLogView.setTextColor(Ui.TEXT_VAR);
        panelLogView.setBackgroundColor(Ui.BG);
        panelLogScroll = new ScrollView(this);
        panelLogScroll.addView(panelLogView);
        logPanel.addView(panelLogScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        // Height is state-driven in refreshPanel (compact while there
        // is no log to show, tall once the bot is running); 64dp is the
        // collapsed default so an empty box never dominates the panel.
        panelLogLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(64));
        panelLogLp.topMargin = dp(12);
        panelView.addView(logPanel, panelLogLp);

        int panelWidth = Math.min(dp(320),
                getResources().getDisplayMetrics().widthPixels - dp(24));
        panelParams = new WindowManager.LayoutParams(
                panelWidth, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        panelParams.gravity = Gravity.TOP | Gravity.START;
        panelParams.x = 0;
        panelParams.y = 0;
    }

    private LinearLayout.LayoutParams rowButtonLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(6);
        return lp;
    }

    private Button pillButton(String text, int fill, int textColor) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(12f);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        Ui.stylePillButton(this, button, fill, textColor);
        button.setPadding(dp(8), dp(8), dp(8), dp(8));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        return button;
    }

    // ---- Icon drag / tap ----

    private class IconTouchListener implements View.OnTouchListener {
        private float downRawX;
        private float downRawY;
        private int startX;
        private int startY;
        private boolean moved;

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    startX = iconParams.x;
                    startY = iconParams.y;
                    moved = false;
                    iconView.setAlpha(1f);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = Math.round(event.getRawX() - downRawX);
                    int dy = Math.round(event.getRawY() - downRawY);
                    if (Math.abs(dx) + Math.abs(dy) > dp(8)) moved = true;
                    if (moved) {
                        DisplayMetrics dm = getResources().getDisplayMetrics();
                        iconParams.x = clamp(startX + dx, 0, dm.widthPixels - iconSizePx);
                        iconParams.y = clamp(startY + dy, 0, dm.heightPixels - iconSizePx);
                        windowManager.updateViewLayout(iconView, iconParams);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    iconView.setAlpha(IDLE_ALPHA);
                    if (!moved) {
                        setPanelVisible(!panelVisible);
                    } else {
                        snapToEdge();
                        prefs.edit()
                                .putInt("overlay_x", iconParams.x)
                                .putInt("overlay_y", iconParams.y)
                                .apply();
                    }
                    return true;
                default:
                    return false;
            }
        }
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private void snapToEdge() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int center = iconParams.x + iconSizePx / 2;
        iconParams.x = center < dm.widthPixels / 2 ? 0 : dm.widthPixels - iconSizePx;
        windowManager.updateViewLayout(iconView, iconParams);
    }

    private void setPanelVisible(boolean visible) {
        panelVisible = visible;
        if (visible) {
            // Place the panel next to the icon, kept on screen.
            DisplayMetrics dm = getResources().getDisplayMetrics();
            panelParams.x = clamp(iconParams.x, 0,
                    Math.max(0, dm.widthPixels - panelParams.width));
            panelParams.y = clamp(iconParams.y + iconSizePx + dp(6), 0,
                    Math.max(0, dm.heightPixels - dp(320)));
            windowManager.updateViewLayout(panelView, panelParams);
            panelView.setVisibility(View.VISIBLE);
            // Re-read the connection (and auto-bind when permission was
            // granted outside the app) before rendering, so the panel
            // never opens on a stale state.
            if (botConnection != null) botConnection.refresh();
            refreshPanel();
            // The coarse clamp above guesses the panel height; correct
            // it with the measured height once laid out so the panel's
            // bottom edge can never run off the screen.
            panelView.post(() -> {
                int h = panelView.getHeight();
                if (h <= 0 || !panelVisible) return;
                DisplayMetrics m = getResources().getDisplayMetrics();
                int maxY = Math.max(0, m.heightPixels - h - dp(8));
                if (panelParams.y > maxY) {
                    panelParams.y = maxY;
                    windowManager.updateViewLayout(panelView, panelParams);
                }
            });
            handler.removeCallbacks(logRefresher);
            handler.postDelayed(logRefresher, 3000);
        } else {
            panelView.setVisibility(View.GONE);
            handler.removeCallbacks(logRefresher);
        }
    }

    // ---- Bot control via the shared BotConnection ----

    // Runs the same connect sequence as MainActivity's Hubungkan button:
    // binder check, Shizuku permission request (the dialog is hosted by
    // the Shizuku manager app, so it works from this service context),
    // then the user-service bind. Progress arrives via connectionListener.
    private void connectFromPanel() {
        switch (botConnection.connect()) {
            case READY:
                panelStatusView.setText("Shizuku: terhubung.");
                break;
            case NO_BINDER:
                panelStatusView.setText(
                        "Shizuku belum aktif — nyalakan Shizuku dulu, lalu tekan HUBUNGKAN lagi.");
                break;
            case PERMISSION_REQUESTED:
                panelStatusView.setText(
                        "Menunggu izin Shizuku — setujui pada dialog yang muncul…");
                break;
            case CONNECTING:
                panelStatusView.setText("Menghubungkan ke Shizuku…");
                break;
            case ERROR:
                panelStatusView.setText(
                        "Gagal menghubungi Shizuku: " + botConnection.getLastErrorMessage());
                break;
        }
    }

    private void startBotFromPanel() {
        if (!botConnection.isReady()) {
            refreshPanel();
            return;
        }
        // Required key depends on the vision provider, same as MainActivity.
        String provider = prefs.getString("vision_provider", "roboflow");
        if ("gemini".equals(provider)) {
            String geminiKey = prefs.getString("gemini_api_key", "").trim();
            if (geminiKey.isEmpty()) {
                panelStatusView.setText("Isi Gemini API key di aplikasi dulu.");
                return;
            }
        } else {
            String key = prefs.getString("api_key", "").trim();
            if (key.isEmpty() || key.equals("YOUR_API_KEY_HERE")) {
                panelStatusView.setText("Isi Roboflow API key di aplikasi dulu.");
                return;
            }
        }
        try {
            int result = botConnection.startBot(BotConfig.build(prefs));
            if (result == 0) {
                panelStatusView.setText("Bot dimulai.");
            } else if (result == 1) {
                panelStatusView.setText("Bot sudah berjalan.");
            } else {
                panelStatusView.setText("Gagal memulai bot — lihat log.");
            }
        } catch (JSONException e) {
            panelStatusView.setText("Gagal memulai bot — lihat log.");
        }
        refreshPanel();
    }

    private void stopBotFromPanel() {
        botConnection.stopBot();
        refreshPanel();
        panelStatusView.setText("Bot dihentikan.");
    }

    private void refreshPanel() {
        if (panelStatusView == null || botConnection == null) return;
        BotConnection.State state = botConnection.getState();
        boolean ready = state == BotConnection.State.READY;
        if (panelStatusDotBg != null) {
            switch (state) {
                case READY:
                    panelStatusDotBg.setColor(Ui.SUCCESS);
                    break;
                case BINDER_NO_PERMISSION:
                    panelStatusDotBg.setColor(Ui.WARNING);
                    break;
                default:
                    panelStatusDotBg.setColor(Ui.ERROR);
                    break;
            }
        }
        // Whole rows swap per state: HUBUNGKAN (full width) while
        // unconnected, Mulai/Stop once READY. Buka Aplikasi is always
        // visible on its own row below them.
        panelConnectRow.setVisibility(ready ? View.GONE : View.VISIBLE);
        panelActionRow.setVisibility(ready ? View.VISIBLE : View.GONE);
        if (!ready) {
            setPanelLogHeight(false);
            switch (state) {
                case NO_BINDER:
                    panelStatusView.setText(
                            "Shizuku: belum aktif — nyalakan Shizuku, lalu tekan HUBUNGKAN.");
                    break;
                case BINDER_NO_PERMISSION:
                    if (botConnection.isPermissionDenied()) {
                        panelStatusView.setText(
                                "Izin Shizuku ditolak — tekan HUBUNGKAN untuk mencoba lagi.");
                    } else if (botConnection.isConnecting()) {
                        panelStatusView.setText("Menghubungkan ke Shizuku…");
                    } else if (botConnection.getLastErrorMessage() != null) {
                        panelStatusView.setText("Gagal menghubungkan: "
                                + botConnection.getLastErrorMessage()
                                + " — tekan HUBUNGKAN untuk mencoba lagi.");
                    } else {
                        panelStatusView.setText(
                                "Shizuku: aktif — tekan HUBUNGKAN untuk menyambung.");
                    }
                    break;
                default:
                    break;
            }
            return;
        }
        panelStatusView.setText(botConnection.isRunning() ? "Bot: berjalan" : "Bot: berhenti");
        String log = botConnection.tailLog(1500);
        setPanelLogHeight(log != null && !log.trim().isEmpty());
        if (log != null && panelLogView != null) {
            panelLogView.setText(log);
            panelLogScroll.post(() -> panelLogScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    /** Compact log well (64dp) until there is log output worth showing. */
    private void setPanelLogHeight(boolean expanded) {
        if (panelLogLp == null) return;
        int target = dp(expanded ? 150 : 64);
        if (panelLogLp.height != target) {
            panelLogLp.height = target;
            if (panelView != null) panelView.requestLayout();
        }
    }
}
