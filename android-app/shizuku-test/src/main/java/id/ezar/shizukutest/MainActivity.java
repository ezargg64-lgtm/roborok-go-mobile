package id.ezar.shizukutest;

import android.app.Activity;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

/**
 * One-button Shizuku diagnostic. On tap it walks the connection steps
 * in order and logs the exact result (or the exact exception) of each:
 *
 *   1. Shizuku.pingBinder
 *   2. binder-received listener (sticky), up to 3 s
 *   3. Shizuku.checkSelfPermission
 *   4. Shizuku.requestPermission + result callback (if not granted)
 *   5. peekUserService, then bindUserService of the trivial EchoService
 *      with the SAME UserServiceArgs values RoboRok ships
 *      (daemon=false, processNameSuffix="bot", debuggable=false,
 *      version=1), waiting up to 35 s for onServiceConnected
 *   6. a remote identity() + echo() call, logged verbatim
 *   7. the newProcess road: IShizukuService.newProcess({"id"}, null, null)
 *      via the public Shizuku.getBinder() (Shizuku.newProcess itself is
 *      private in API 13.1.5), logging stdout and the exit code. Runs
 *      after step 6, or right after the step-5 timeout — the whole point
 *      is that it must work even where the user-service road is dead.
 *
 * The server-side start timeout is 30 s and an expired start is dropped
 * silently (the record removes itself without any callback), so the
 * 35 s bind wait is what distinguishes "slow" from "never attaches".
 */
public class MainActivity extends Activity {

    private static final int PERMISSION_REQUEST_CODE = 42;
    private static final long BINDER_WAIT_MS = 3000;
    private static final long PERMISSION_WAIT_MS = 30000;
    private static final long BIND_WAIT_MS = 35000;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextView logView;
    private Button testButton;
    private long testStartMs;

    private Shizuku.UserServiceArgs serviceArgs;
    private IEchoService echoService;

    private volatile boolean binderListenerFired;
    private volatile boolean permissionCallbackFired;
    private volatile int permissionGrantResult;
    private volatile boolean connectedFired;
    private volatile boolean step7Ran;

    private final Shizuku.OnBinderReceivedListener binderListener =
            () -> binderListenerFired = true;

    private final Shizuku.OnRequestPermissionResultListener permissionListener =
            (requestCode, grantResult) -> {
                if (requestCode != PERMISSION_REQUEST_CODE) {
                    log("4. callback izin dengan requestCode asing: " + requestCode
                            + " (diabaikan)");
                    return;
                }
                permissionCallbackFired = true;
                permissionGrantResult = grantResult;
                log("4. callback izin diterima: requestCode=" + requestCode
                        + " grantResult=" + grantResult
                        + " (" + (grantResult == PackageManager.PERMISSION_GRANTED
                                ? "GRANTED" : "DENIED") + ")");
            };

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            connectedFired = true;
            String descriptor;
            try {
                descriptor = binder.getInterfaceDescriptor();
            } catch (Throwable e) {
                descriptor = "<gagal: " + describe(e) + ">";
            }
            log("5. onServiceConnected: component=" + name.flattenToShortString()
                    + " descriptor=" + descriptor
                    + " pingBinder=" + binder.pingBinder());
            echoService = IEchoService.Stub.asInterface(binder);
            step6RemoteCalls();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            log("5. onServiceDisconnected: " + name.flattenToShortString());
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        testButton = new Button(this);
        testButton.setText("TES KONEKSI");
        testButton.setOnClickListener(v -> runTest());
        root.addView(testButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(12);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(logView);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0);
        scrollParams.weight = 1;
        scrollParams.topMargin = pad;
        root.addView(scroll, scrollParams);

        setContentView(root);

        serviceArgs = new Shizuku.UserServiceArgs(new ComponentName(
                getPackageName(), EchoService.class.getName()))
                .daemon(false)
                .processNameSuffix("bot")
                .debuggable(false)
                .version(1);

        try {
            Shizuku.addRequestPermissionResultListener(permissionListener);
        } catch (Throwable e) {
            log("Gagal memasang listener izin: " + describe(e));
        }

        showStoredCrashReport();
        log("Siap. Paket: " + getPackageName());
        log("Tekan TES KONEKSI saat Shizuku sudah berjalan.");
    }

    // ---- Test sequence ----

    private void runTest() {
        testButton.setEnabled(false);
        connectedFired = false;
        permissionCallbackFired = false;
        binderListenerFired = false;
        step7Ran = false;
        echoService = null;
        testStartMs = System.currentTimeMillis();
        logView.setText("");
        log("=== TES KONEKSI SHIZUKU ===");
        step1PingBinder();
    }

    private void step1PingBinder() {
        try {
            log("1. Shizuku.pingBinder() = " + Shizuku.pingBinder());
        } catch (Throwable e) {
            log("1. Shizuku.pingBinder() melempar: " + describe(e));
        }
        step2WaitBinder();
    }

    private void step2WaitBinder() {
        try {
            Shizuku.addBinderReceivedListenerSticky(binderListener);
        } catch (Throwable e) {
            log("2. addBinderReceivedListenerSticky melempar: " + describe(e));
        }
        waitUntil(() -> binderListenerFired || safePingBinder(), BINDER_WAIT_MS,
                () -> {
                    log("2. binder diterima (listenerFired=" + binderListenerFired
                            + ", pingBinder=" + safePingBinder() + ")");
                    logServerIdentity();
                    step3CheckPermission();
                },
                () -> {
                    log("2. TIMEOUT " + BINDER_WAIT_MS + " ms: binder belum diterima. "
                            + "Shizuku server tidak mengirim binder ke aplikasi ini. "
                            + "Tes berhenti.");
                    finishTest();
                });
    }

    private void logServerIdentity() {
        try {
            log("   server: getVersion()=" + Shizuku.getVersion()
                    + " getServerPatchVersion()=" + Shizuku.getServerPatchVersion()
                    + " getUid()=" + Shizuku.getUid()
                    + " (uid 2000 = shell/adb, 0 = root)");
        } catch (Throwable e) {
            log("   server: identitas gagal dibaca: " + describe(e));
        }
    }

    private void step3CheckPermission() {
        int result;
        try {
            result = Shizuku.checkSelfPermission();
            log("3. Shizuku.checkSelfPermission() = " + result
                    + " (" + (result == PackageManager.PERMISSION_GRANTED
                            ? "GRANTED" : "DENIED") + ")");
        } catch (Throwable e) {
            log("3. checkSelfPermission melempar: " + describe(e) + ". Tes berhenti.");
            finishTest();
            return;
        }
        if (result == PackageManager.PERMISSION_GRANTED) {
            step5PeekAndBind();
        } else {
            step4RequestPermission();
        }
    }

    private void step4RequestPermission() {
        try {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE);
            log("4. requestPermission(" + PERMISSION_REQUEST_CODE + ") terkirim, "
                    + "menunggu callback (maks " + (PERMISSION_WAIT_MS / 1000) + " d)...");
        } catch (Throwable e) {
            log("4. requestPermission melempar: " + describe(e) + ". Tes berhenti.");
            finishTest();
            return;
        }
        waitUntil(() -> permissionCallbackFired, PERMISSION_WAIT_MS,
                () -> {
                    try {
                        int again = Shizuku.checkSelfPermission();
                        log("4. checkSelfPermission ulang = " + again
                                + " (" + (again == PackageManager.PERMISSION_GRANTED
                                        ? "GRANTED" : "DENIED") + ")");
                    } catch (Throwable e) {
                        log("4. checkSelfPermission ulang melempar: " + describe(e));
                    }
                    if (permissionGrantResult == PackageManager.PERMISSION_GRANTED) {
                        step5PeekAndBind();
                    } else {
                        log("Izin tidak diberikan. Tes berhenti.");
                        finishTest();
                    }
                },
                () -> {
                    log("4. TIMEOUT: callback izin tidak pernah tiba. "
                            + "Hasil requestPermission hilang di jalan "
                            + "(listener tidak terpanggil). Tes berhenti.");
                    finishTest();
                });
    }

    private void step5PeekAndBind() {
        try {
            int peek = Shizuku.peekUserService(serviceArgs, serviceConnection);
            log("5. peekUserService = " + peek
                    + " (-1 = service belum jalan, >= 0 = versi service yang sedang jalan)");
        } catch (Throwable e) {
            log("5. peekUserService melempar: " + describe(e));
        }
        if (connectedFired) {
            // peek alone delivered the connection because the service
            // was already running.
            return;
        }
        try {
            Shizuku.bindUserService(serviceArgs, serviceConnection);
            log("5. bindUserService(args: daemon=false, suffix=\"bot\", "
                    + "debuggable=false, version=1) dipanggil. "
                    + "Menunggu onServiceConnected (maks " + (BIND_WAIT_MS / 1000) + " d)...");
        } catch (Throwable e) {
            log("5. bindUserService melempar: " + describe(e) + ". Tes berhenti.");
            finishTest();
            return;
        }
        waitUntil(() -> connectedFired, BIND_WAIT_MS,
                () -> { /* onServiceConnected melanjutkan ke langkah 6 */ },
                () -> {
                    log("5. TIMEOUT " + (BIND_WAIT_MS / 1000) + " d: onServiceConnected "
                            + "tidak pernah dipanggil.");
                    try {
                        int peek = Shizuku.peekUserService(serviceArgs, serviceConnection);
                        log("5. peekUserService sesudah timeout = " + peek);
                    } catch (Throwable e) {
                        log("5. peekUserService sesudah timeout melempar: " + describe(e));
                    }
                    log("KESIMPULAN SEMENTARA: binder dan izin OK, tapi proses user "
                            + "service tidak pernah attach ke server dalam batas waktu "
                            + "server (30 d). Kegagalan ada di putaran start proses "
                            + "service (server -> app_process -> kirim binder balik "
                            + "lewat aplikasi Shizuku), bukan di izin dan bukan di "
                            + "langkah bind di aplikasi ini.");
                    log("Lanjut ke langkah 7: tes jalur newProcess, yang tidak "
                            + "memakai putaran start user service sama sekali.");
                    step7NewProcess();
                });
    }

    private void step6RemoteCalls() {
        new Thread(() -> {
            try {
                String identity = echoService.identity();
                log("6. identity() -> " + identity);
            } catch (Throwable e) {
                log("6. identity() melempar: " + describe(e));
            }
            try {
                String echo = echoService.echo("tes-123");
                log("6. echo(\"tes-123\") -> " + echo);
            } catch (Throwable e) {
                log("6. echo() melempar: " + describe(e));
            }
            log("KESIMPULAN SEMENTARA: jalur Shizuku di HP ini SEHAT — service "
                    + "trivial dengan kontrak resmi bisa bind dan menjawab. "
                    + "Kalau RoboRok tetap tidak bisa, masalahnya ada di service "
                    + "atau konfigurasi RoboRok sendiri, bukan di Shizuku/HP.");
            step7NewProcess();
        }).start();
    }

    /**
     * Step 7 — the newProcess road. Shizuku.newProcess is private static
     * in API 13.1.5 (deprecated, "planned to be removed from Shizuku API
     * 14"), so this calls the identical service method through the
     * public Shizuku.getBinder(): IShizukuService.newProcess makes the
     * SERVER run the command as shell uid — no app_process start, no
     * sendBinder round-trip through the manager app. It needs only the
     * binder + permission proven in steps 1-4, and it must fail fast
     * and loud: every call here is a direct binder call with no waits.
     */
    private void step7NewProcess() {
        if (step7Ran) {
            finishTest();
            return;
        }
        step7Ran = true;
        new Thread(() -> {
            try {
                IBinder binder = Shizuku.getBinder();
                if (binder == null) {
                    log("7. Shizuku.getBinder() = null. Jalur newProcess tidak "
                            + "bisa dites tanpa binder.");
                    finishTest();
                    return;
                }
                IShizukuService service = IShizukuService.Stub.asInterface(binder);
                IRemoteProcess process = service.newProcess(
                        new String[]{"id"}, null, null);
                if (process == null) {
                    log("7. IShizukuService.newProcess mengembalikan null.");
                    finishTest();
                    return;
                }
                // "id" prints a single line and exits; drain stdout to
                // EOF first, then the exit code, then stderr (kept
                // separate so a chatty stderr can never block stdout).
                String stdout = readFully(
                        new ParcelFileDescriptor.AutoCloseInputStream(
                                process.getInputStream()));
                int exitCode = process.waitFor();
                String stderr = readFully(
                        new ParcelFileDescriptor.AutoCloseInputStream(
                                process.getErrorStream()));
                log("7. newProcess({\"id\"}, null, null) stdout: "
                        + stdout.trim());
                if (!stderr.trim().isEmpty()) {
                    log("7. newProcess stderr: " + stderr.trim());
                }
                log("7. newProcess exit code: " + exitCode);
                if (exitCode == 0 && stdout.contains("uid=2000")) {
                    log("KESIMPULAN AKHIR: jalur newProcess HIDUP di HP ini — "
                            + "server menjalankan perintah sebagai shell "
                            + "(uid 2000). Transport inilah yang akan dipakai "
                            + "RoboRok mulai v0.7.0.");
                } else {
                    log("KESIMPULAN AKHIR: newProcess jalan tapi hasilnya di "
                            + "luar dugaan (lihat stdout/exit code di atas).");
                }
            } catch (Throwable e) {
                log("7. newProcess melempar: " + describe(e));
                log("KESIMPULAN AKHIR: jalur newProcess JUGA gagal di HP ini. "
                        + "Lihat exception di atas — ini kegagalan langsung "
                        + "dari server, bukan timeout diam-diam.");
            }
            finishTest();
        }).start();
    }

    private static String readFully(InputStream in) throws java.io.IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int n;
            while ((n = stream.read(buffer)) != -1) {
                out.write(buffer, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private void finishTest() {
        handler.post(() -> testButton.setEnabled(true));
        log("=== TES SELESAI (" + (System.currentTimeMillis() - testStartMs) + " ms) ===");
    }

    // ---- Helpers ----

    private interface Condition {
        boolean check();
    }

    private void waitUntil(Condition condition, long timeoutMs,
                           Runnable onOk, Runnable onTimeout) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        Runnable[] poll = new Runnable[1];
        poll[0] = () -> {
            if (condition.check()) {
                onOk.run();
            } else if (System.currentTimeMillis() >= deadline) {
                onTimeout.run();
            } else {
                handler.postDelayed(poll[0], 100);
            }
        };
        poll[0].run();
    }

    private boolean safePingBinder() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable e) {
            return false;
        }
    }

    private static String describe(Throwable e) {
        String msg = e.getMessage();
        return e.getClass().getName() + (msg != null ? ": " + msg : "");
    }

    private void log(String text) {
        handler.post(() -> {
            long elapsed = testStartMs == 0 ? 0 : System.currentTimeMillis() - testStartMs;
            logView.append("[" + elapsed + " ms] " + text + "\n");
        });
    }

    private void showStoredCrashReport() {
        try {
            File file = TestApp.crashFile(this);
            if (file.exists()) {
                String text = new String(Files.readAllBytes(file.toPath()),
                        StandardCharsets.UTF_8);
                logView.setText("LAPORAN ERROR TERAKHIR:\n" + text + "\n---\n");
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        } catch (Throwable ignored) {
        }
    }
}
