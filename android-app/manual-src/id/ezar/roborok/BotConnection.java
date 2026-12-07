package id.ezar.roborok;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

/**
 * The single owner of everything Shizuku in the app process: binder state,
 * permission state, and the bot process itself. MainActivity and
 * OverlayService both render from this class, so the two UIs can never
 * disagree about the connection.
 *
 * Transport (v0.7.0): the bot runs as a process executed BY the Shizuku
 * server (IShizukuService.newProcess, reached through the public
 * Shizuku.getBinder()). Shizuku.newProcess itself is private static in
 * API 13.1.5 — deprecated, "planned to be removed from Shizuku API 14" —
 * but the service method behind it is the identical call, and it needs
 * only the binder + permission.
 *
 * Why not a user service anymore: on the owner's MIUI device the
 * user-service start round-trip (server -> app_process -> sendBinder
 * back through the manager app's provider) dies silently — bind calls
 * timed out after 35 s with a trivial service, proven by the Shizuku
 * Test diagnostic app, while binder delivery and the permission grant
 * worked perfectly and other apps that execute through the server
 * (MT Manager, ZArchiver) work on the same phone. newProcess skips that
 * round-trip entirely: the server runs the command as shell uid.
 *
 * States:
 *   NO_BINDER            — Shizuku server not running, binder not received.
 *   BINDER_NO_PERMISSION — binder alive, permission not granted yet.
 *   READY                — binder alive + permission granted; bot
 *                          commands can run.
 *
 * Every Shizuku call is wrapped in try/catch Throwable. With Shizuku
 * stopped, most API calls throw IllegalStateException from
 * requireService(), and a missing Shizuku library class surfaces as
 * NoClassDefFoundError (an Error, not an Exception). Both must only
 * degrade the reported state, never crash the process.
 */
public final class BotConnection {

    public enum State {NO_BINDER, BINDER_NO_PERMISSION, READY}

    public enum ConnectResult {READY, NO_BINDER, PERMISSION_REQUESTED, CONNECTING, ERROR}

    public interface Listener {
        void onStateChanged(State state);
    }

    private static final int PERMISSION_REQUEST_CODE = 0;

    private static final String WORK_DIR = "/data/local/tmp/roborok";
    private static final String CONFIG_PATH = WORK_DIR + "/config.json";
    // The old user service ran the bot with the inherited environment
    // plus this PATH override; newProcess replaces the environment
    // wholesale, so PATH is the one variable we pass explicitly.
    private static final String[] SHELL_ENV = {"PATH=/system/bin:/system/xbin"};
    private static final int LOG_CAP_CHARS = 64 * 1024;

    private static BotConnection instance;

    public static synchronized BotConnection get(Context context) {
        if (instance == null) {
            instance = new BotConnection(context.getApplicationContext());
        }
        return instance;
    }

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    private boolean permissionDenied;
    private boolean permissionRequestInFlight;
    private String lastErrorMessage;
    private volatile State state = State.NO_BINDER;

    // The bot process, executed by the Shizuku server. botStdin is the
    // stream feeding the process's stdin; it is deliberately kept open
    // for the process's whole lifetime (the old user-service design held
    // the same pipe open), and closed only by stopBot().
    private IRemoteProcess botProcess;
    private OutputStream botStdin;
    private final StringBuilder logBuffer = new StringBuilder();

    private final Shizuku.OnBinderReceivedListener binderReceivedListener =
            () -> updateState(false);

    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> {
        // The bot process was a child of the dead server; its binder is
        // gone with it. Drop the references so isRunning() reports false
        // instead of throwing at a dead binder forever.
        botProcess = null;
        botStdin = null;
        updateState(false);
    };

    // Registered once here, not per UI, so a permission request started
    // from the overlay panel (a Service context) completes exactly like
    // one started from the activity. Shizuku's permission dialog itself is
    // hosted by the Shizuku manager app, so no Activity is needed to ask.
    private final Shizuku.OnRequestPermissionResultListener permissionListener =
            (requestCode, grantResult) -> {
                if (requestCode != PERMISSION_REQUEST_CODE) return;
                permissionRequestInFlight = false;
                // Re-check the real permission state instead of trusting
                // the callback value alone: the grant may have been made
                // (or revoked) in Shizuku's own app-management screen, and
                // the UIs must render what Shizuku actually holds now.
                permissionDenied = !(grantResult == PackageManager.PERMISSION_GRANTED
                        || hasPermission());
                // Force the notify even when the state value did not move
                // (a denial leaves BINDER_NO_PERMISSION unchanged, but the
                // UIs still need to re-render, e.g. "izin ditolak").
                updateState(true);
            };

    private BotConnection(Context appContext) {
        this.appContext = appContext;
        try {
            Shizuku.addBinderReceivedListener(binderReceivedListener);
            Shizuku.addBinderDeadListener(binderDeadListener);
            Shizuku.addRequestPermissionResultListener(permissionListener);
        } catch (Throwable ignored) {
            // Listener bookkeeping must never break process startup.
        }
        updateState(false);
    }

    // ---- Observers ----

    public void addListener(Listener listener) {
        listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    // ---- State ----

    public State getState() {
        return state;
    }

    /** READY means exactly: binder received + permission granted. */
    public boolean isReady() {
        return hasPermission();
    }

    public boolean isPermissionDenied() {
        return permissionDenied;
    }

    /** True while a permission request is waiting for the user's answer. */
    public boolean isConnecting() {
        return permissionRequestInFlight;
    }

    public String getLastErrorMessage() {
        return lastErrorMessage;
    }

    /** True when the binder is alive and Shizuku permission is granted. */
    public boolean hasPermission() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * Recompute the state from Shizuku right now and notify on change.
     * This is also what completes a connection the user authorized
     * elsewhere: a grant made in Shizuku's own app-management screen
     * produces no callback here, but the next refresh() recomputes the
     * state from checkSelfPermission() and lands on READY. It never
     * triggers a permission request; asking stays in connect().
     */
    public void refresh() {
        updateState(false);
    }

    private State computeState() {
        try {
            if (!Shizuku.pingBinder()) return State.NO_BINDER;
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                return State.READY;
            }
        } catch (Throwable e) {
            return State.NO_BINDER;
        }
        return State.BINDER_NO_PERMISSION;
    }

    private void updateState(boolean forceNotify) {
        State newState = computeState();
        boolean changed = newState != state;
        state = newState;
        if (changed || forceNotify) {
            final State snapshot = newState;
            mainHandler.post(() -> {
                for (Listener listener : listeners) {
                    listener.onStateChanged(snapshot);
                }
            });
        }
    }

    // ---- Connect sequence (shared by the activity and the panel) ----

    /**
     * Runs the connect sequence: binder check, then the permission
     * request if needed. There is no bind step anymore — READY is
     * reached the moment the permission lands, which the permission
     * listener reports to observers.
     */
    public ConnectResult connect() {
        permissionDenied = false;
        lastErrorMessage = null;
        try {
            if (!Shizuku.pingBinder()) {
                updateState(false);
                return ConnectResult.NO_BINDER;
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                updateState(false);
                return ConnectResult.READY;
            }
            permissionRequestInFlight = true;
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE);
            updateState(false);
            return ConnectResult.PERMISSION_REQUESTED;
        } catch (Throwable e) {
            permissionRequestInFlight = false;
            lastErrorMessage = describe(e);
            updateState(false);
            return ConnectResult.ERROR;
        }
    }

    // ---- Remote process plumbing ----

    /**
     * The one transport primitive: ask the Shizuku server to execute a
     * command as shell uid. This is the call the private
     * Shizuku.newProcess wraps; we reach the same IShizukuService
     * method through the public Shizuku.getBinder().
     */
    private IRemoteProcess newProcess(String[] cmd, String[] env, String dir)
            throws Exception {
        IBinder binder = Shizuku.getBinder();
        if (binder == null) {
            throw new IllegalStateException("binder Shizuku belum diterima");
        }
        IShizukuService service = IShizukuService.Stub.asInterface(binder);
        IRemoteProcess process = service.newProcess(cmd, env, dir);
        if (process == null) {
            throw new IllegalStateException("server Shizuku mengembalikan proses null");
        }
        return process;
    }

    private static InputStream inputOf(ParcelFileDescriptor pfd) {
        return new ParcelFileDescriptor.AutoCloseInputStream(pfd);
    }

    private static OutputStream outputOf(ParcelFileDescriptor pfd) {
        return new ParcelFileDescriptor.AutoCloseOutputStream(pfd);
    }

    private static String readFully(InputStream in) throws Exception {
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

    private static String describe(Throwable e) {
        String msg = e.getMessage();
        return e.getClass().getSimpleName() + (msg != null ? ": " + msg : "");
    }

    // ---- Log buffer (what tailLog serves; the UIs poll it) ----

    private void appendLog(String line) {
        synchronized (logBuffer) {
            logBuffer.append(line).append('\n');
            if (logBuffer.length() > LOG_CAP_CHARS) {
                int cut = logBuffer.indexOf("\n", logBuffer.length() - LOG_CAP_CHARS);
                if (cut >= 0) {
                    logBuffer.delete(0, cut + 1);
                }
            }
        }
    }

    /** Copies one stream of the bot process into the log, line by line. */
    private void pumpStream(final IRemoteProcess process, final boolean stdout) {
        Thread thread = new Thread(() -> {
            try {
                InputStream in = inputOf(stdout
                        ? process.getInputStream() : process.getErrorStream());
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(in, StandardCharsets.UTF_8));
                String line;
                while ((line = reader.readLine()) != null) {
                    appendLog(line);
                }
            } catch (Throwable ignored) {
                // Stream closed by stopBot() or a dead binder: the
                // watcher thread reports the process exit itself.
            }
        }, stdout ? "roborok-log-stdout" : "roborok-log-stderr");
        thread.setDaemon(true);
        thread.start();
    }

    /** Notes the bot's exit in the log once it ends, however it ends. */
    private void watchExit(final IRemoteProcess process) {
        Thread thread = new Thread(() -> {
            try {
                int code = process.waitFor();
                appendLog("Proses bot berakhir, exit=" + code + ".");
            } catch (Throwable e) {
                appendLog("Proses bot terputus: " + describe(e));
            }
            synchronized (BotConnection.this) {
                if (botProcess == process) {
                    botProcess = null;
                    botStdin = null;
                }
            }
        }, "roborok-exit-watch");
        thread.setDaemon(true);
        thread.start();
    }

    // ---- Bot commands (valid only in READY; safe no-ops otherwise) ----

    /**
     * Starts the bot. Returns 0 when started, 1 when already running,
     * -1 on failure; failures are written to the log AND kept in
     * lastErrorMessage so the UIs can show them instead of swallowing
     * them (the old binding swallowed bind errors on two of three paths).
     *
     * Two server-executed steps mirror what the old user service did,
     * so the Go binary's interface is unchanged:
     *   1. setup — mkdir the work dir and write config.json into it,
     *      the JSON fed through the setup process's stdin;
     *   2. launch — run the Go binary with the work dir as cwd and the
     *      same PATH the old service set, stdin held open, stdout and
     *      stderr pumped into the log buffer.
     */
    public int startBot(String configJson) {
        if (isRunning()) return 1;
        if (!isReady()) {
            lastErrorMessage = "Shizuku belum siap (binder/izin belum lengkap)";
            appendLog("Gagal memulai bot: " + lastErrorMessage);
            return -1;
        }
        try {
            // 1. Setup: create the work dir, write the config via stdin.
            IRemoteProcess setup = newProcess(
                    new String[]{"/system/bin/sh", "-c",
                            "mkdir -p " + WORK_DIR + " && cat > " + CONFIG_PATH},
                    SHELL_ENV, null);
            OutputStream setupIn = outputOf(setup.getOutputStream());
            setupIn.write(configJson.getBytes(StandardCharsets.UTF_8));
            setupIn.flush();
            setupIn.close();
            boolean finished = setup.waitForTimeout(15, "SECONDS");
            int setupExit = finished ? setup.exitValue() : -1;
            String setupOut = readFully(inputOf(setup.getInputStream()));
            String setupErr = readFully(inputOf(setup.getErrorStream()));
            if (!finished || setupExit != 0) {
                throw new IllegalStateException("setup config gagal (exit="
                        + setupExit + ")"
                        + (setupErr.trim().isEmpty() ? "" : ": " + setupErr.trim())
                        + (setupOut.trim().isEmpty() ? "" : " / " + setupOut.trim()));
            }

            // 2. Launch: the Go binary, stdin held open for its lifetime.
            String binaryPath =
                    appContext.getApplicationInfo().nativeLibraryDir + "/libroborok.so";
            IRemoteProcess process = newProcess(
                    new String[]{binaryPath}, SHELL_ENV, WORK_DIR);
            OutputStream stdin = outputOf(process.getOutputStream());
            synchronized (this) {
                botProcess = process;
                botStdin = stdin;
            }
            pumpStream(process, true);
            pumpStream(process, false);
            watchExit(process);
            lastErrorMessage = null;
            appendLog("Bot dimulai (proses dijalankan server Shizuku).");
            return 0;
        } catch (Throwable e) {
            lastErrorMessage = describe(e);
            appendLog("Gagal memulai bot: " + lastErrorMessage);
            synchronized (this) {
                botProcess = null;
                botStdin = null;
            }
            return -1;
        }
    }

    /** Stops the bot: close its stdin first, then destroy the process. */
    public void stopBot() {
        IRemoteProcess process;
        OutputStream stdin;
        synchronized (this) {
            process = botProcess;
            stdin = botStdin;
            botProcess = null;
            botStdin = null;
        }
        if (stdin != null) {
            try {
                stdin.close();
            } catch (Throwable ignored) {
            }
        }
        if (process != null) {
            try {
                process.destroy();
            } catch (Throwable ignored) {
            }
        }
    }

    public boolean isRunning() {
        IRemoteProcess process;
        synchronized (this) {
            process = botProcess;
        }
        if (process == null) return false;
        try {
            return process.alive();
        } catch (Throwable e) {
            return false;
        }
    }

    /** Returns the tail of the bot log ("(log kosong)" while empty). */
    public String tailLog(int maxChars) {
        synchronized (logBuffer) {
            if (logBuffer.length() == 0) return "(log kosong)";
            if (logBuffer.length() <= maxChars) return logBuffer.toString();
            return logBuffer.substring(logBuffer.length() - maxChars);
        }
    }
}
