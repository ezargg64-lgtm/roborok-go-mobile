package id.ezar.roborok;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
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

import rikka.shizuku.Shizuku;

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
    private TextView panelStatusView;
    private TextView panelLogView;
    private ScrollView panelLogScroll;
    private boolean panelVisible;

    private IRoborokService botService;
    private Shizuku.UserServiceArgs botArgs;

    private final ServiceConnection botConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            botService = IRoborokService.Stub.asInterface(binder);
            refreshPanel();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            botService = null;
            refreshPanel();
        }
    };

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
        buildIcon();
        buildPanel();
        try {
            windowManager.addView(iconView, iconParams);
            windowManager.addView(panelView, panelParams);
        } catch (Exception e) {
            // Overlay permission revoked while running, etc.
            stopSelf();
            return;
        }
        connectBotService();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacks(logRefresher);
        if (windowManager != null) {
            if (iconView != null) windowManager.removeView(iconView);
            if (panelView != null) windowManager.removeView(panelView);
        }
        if (botArgs != null) {
            try {
                Shizuku.unbindUserService(botArgs, botConnection, true);
            } catch (Exception ignored) {
            }
            botService = null;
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
        bg.setColor(0xFF3949AB);
        bg.setStroke(dp(2), 0xFF9FA8DA);

        iconView = new TextView(this);
        iconView.setText("R");
        iconView.setTextSize(24f);
        iconView.setTypeface(Typeface.DEFAULT_BOLD);
        iconView.setTextColor(Color.WHITE);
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
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(16));
        bg.setColor(0xE6212121);

        panelView = new LinearLayout(this);
        panelView.setOrientation(LinearLayout.VERTICAL);
        panelView.setPadding(dp(14), dp(10), dp(14), dp(12));
        panelView.setBackground(bg);
        panelView.setVisibility(View.GONE);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("RoboRok");
        title.setTextSize(15f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        header.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button closeBtn = smallButton("✕");
        closeBtn.setOnClickListener(v -> setPanelVisible(false));
        header.addView(closeBtn);
        panelView.addView(header);

        panelStatusView = new TextView(this);
        panelStatusView.setTextSize(12f);
        panelStatusView.setTextColor(0xFFB0BEC5);
        panelStatusView.setPadding(0, dp(4), 0, dp(6));
        panelView.addView(panelStatusView);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button startBtn = smallButton("Mulai");
        startBtn.setOnClickListener(v -> startBotFromPanel());
        btnRow.addView(startBtn);
        Button stopBtn = smallButton("Stop");
        stopBtn.setOnClickListener(v -> stopBotFromPanel());
        btnRow.addView(stopBtn);
        Button openBtn = smallButton("Buka Aplikasi");
        openBtn.setOnClickListener(v -> {
            Intent intent = new Intent(this, MainActivity.class)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            setPanelVisible(false);
        });
        btnRow.addView(openBtn);
        panelView.addView(btnRow);

        panelLogView = new TextView(this);
        panelLogView.setTextSize(10f);
        panelLogView.setTypeface(Typeface.MONOSPACE);
        panelLogView.setTextColor(0xFFCFD8DC);
        panelLogScroll = new ScrollView(this);
        panelLogScroll.addView(panelLogView);
        panelView.addView(panelLogScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(150)));
        panelLogView.setPadding(0, dp(6), 0, 0);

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

    private Button smallButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(12f);
        button.setPadding(dp(6), 0, dp(6), 0);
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
            refreshPanel();
            handler.removeCallbacks(logRefresher);
            handler.postDelayed(logRefresher, 3000);
        } else {
            panelView.setVisibility(View.GONE);
            handler.removeCallbacks(logRefresher);
        }
    }

    // ---- Bot control via the panel's own Shizuku binding ----

    private void connectBotService() {
        if (botService != null) return;
        // checkSelfPermission/bindUserService throw IllegalStateException
        // when the Shizuku binder is not (or no longer) received; with
        // Shizuku stopped the panel simply stays unconnected.
        try {
            if (!Shizuku.pingBinder()) return;
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return;
            botArgs = new Shizuku.UserServiceArgs(
                    new ComponentName(getPackageName(), RoborokService.class.getName()))
                    .daemon(false).processNameSuffix("bot").debuggable(false).version(1);
            Shizuku.bindUserService(botArgs, botConnection);
        } catch (Throwable ignored) {
            // Throwable, not Exception: a missing Shizuku library class
            // surfaces as NoClassDefFoundError (an Error) on first touch.
        }
    }

    private void startBotFromPanel() {
        if (botService == null) {
            connectBotService();
            if (botService == null) {
                panelStatusView.setText(
                        "Shizuku belum terhubung — buka aplikasi RoboRok dan hubungkan Shizuku dulu.");
                return;
            }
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
        String binaryPath = getApplicationInfo().nativeLibraryDir + "/libroborok.so";
        try {
            int result = botService.startBot(BotConfig.build(prefs), binaryPath);
            if (result == 0) {
                panelStatusView.setText("Bot dimulai.");
            } else if (result == 1) {
                panelStatusView.setText("Bot sudah berjalan.");
            } else {
                panelStatusView.setText("Gagal memulai bot — lihat log.");
            }
        } catch (RemoteException | JSONException e) {
            panelStatusView.setText("Gagal memulai bot — lihat log.");
        }
        refreshPanel();
    }

    private void stopBotFromPanel() {
        if (botService != null) {
            try {
                botService.stopBot();
                panelStatusView.setText("Bot dihentikan.");
            } catch (RemoteException ignored) {
            }
        }
        refreshPanel();
    }

    private void refreshPanel() {
        if (panelStatusView == null) return;
        if (panelStatusView != null) {
            if (botService == null) {
                panelStatusView.setText(
                        "Shizuku: belum terhubung (buka aplikasi untuk menghubungkan).");
            } else {
                try {
                    panelStatusView.setText(botService.isRunning()
                            ? "Bot: berjalan" : "Bot: berhenti");
                } catch (RemoteException e) {
                    panelStatusView.setText("Shizuku: terputus");
                }
            }
        }
        if (botService != null && panelLogView != null) {
            try {
                panelLogView.setText(botService.tailLog(1500));
                panelLogScroll.post(() -> panelLogScroll.fullScroll(View.FOCUS_DOWN));
            } catch (Exception ignored) {
            }
        }
    }
}
