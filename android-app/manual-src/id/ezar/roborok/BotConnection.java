package id.ezar.roborok;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import rikka.shizuku.Shizuku;

/**
 * The single owner of everything Shizuku in the app process: binder state,
 * permission state, and the one IRoborokService user-service binding.
 * MainActivity and OverlayService both render from this class, so the two
 * UIs can never disagree about the connection.
 *
 * Why this exists: before v0.5.4 each UI ran its own Shizuku logic. The
 * activity connected fine, but the overlay's separate binding silently
 * never completed (it refused to bind without permission and nothing in
 * the panel could grant it), so the panel sat forever on "belum
 * terhubung" with a dead Mulai button. Now the panel's HUBUNGKAN button
 * runs the exact same connect sequence as the activity's.
 *
 * States:
 *   NO_BINDER            — Shizuku server not running, binder not received.
 *   BINDER_NO_PERMISSION — binder alive, user service not connected yet:
 *                          permission missing, or the bind is in flight.
 *   READY                — user service connected; bot commands can run.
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

    private IRoborokService service;
    private Shizuku.UserServiceArgs serviceArgs;
    private boolean bindInFlight;
    private boolean permissionDenied;
    private String lastErrorMessage;
    private volatile State state = State.NO_BINDER;

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = IRoborokService.Stub.asInterface(binder);
            bindInFlight = false;
            updateState(false);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            bindInFlight = false;
            updateState(false);
        }
    };

    private final Shizuku.OnBinderReceivedListener binderReceivedListener =
            () -> updateState(false);

    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> {
        // The user-service binding dies together with the binder.
        service = null;
        bindInFlight = false;
        updateState(false);
    };

    // Registered once here, not per UI, so a permission request started
    // from the overlay panel (a Service context) completes exactly like
    // one started from the activity. Shizuku's permission dialog itself is
    // hosted by the Shizuku manager app, so no Activity is needed to ask.
    private final Shizuku.OnRequestPermissionResultListener permissionListener =
            (requestCode, grantResult) -> {
                if (requestCode != PERMISSION_REQUEST_CODE) return;
                // Re-check the real permission state instead of trusting
                // the callback value alone: the grant may have been made
                // (or revoked) in Shizuku's own app-management screen, and
                // the UIs must render what Shizuku actually holds now.
                if (grantResult == PackageManager.PERMISSION_GRANTED
                        || hasPermission()) {
                    permissionDenied = false;
                    bindUserService();
                } else {
                    permissionDenied = true;
                }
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

    public boolean isReady() {
        return service != null;
    }

    public boolean isPermissionDenied() {
        return permissionDenied;
    }

    /** True while a user-service bind is in flight. */
    public boolean isConnecting() {
        return bindInFlight;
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
     * Also completes a connection the user already authorized elsewhere:
     * when the binder is alive and permission is already granted (for
     * example granted from Shizuku's own app-management list, where no
     * callback reaches this app) but the user service is not bound yet,
     * bind now so the state can reach READY without another tap. This
     * never triggers a permission request; asking stays in connect().
     */
    public void refresh() {
        updateState(false);
        if (state == State.BINDER_NO_PERMISSION && service == null
                && !bindInFlight && hasPermission()) {
            bindUserService();
            updateState(false);
        }
    }

    private State computeState() {
        if (service != null) return State.READY;
        try {
            if (!Shizuku.pingBinder()) return State.NO_BINDER;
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
     * Runs the full connect sequence: binder check, permission request if
     * needed, then the user-service bind. Permission results and the bind
     * itself complete asynchronously; observers are notified on every
     * state change, including the final READY.
     */
    public ConnectResult connect() {
        permissionDenied = false;
        lastErrorMessage = null;
        try {
            if (service != null) return ConnectResult.READY;
            if (!Shizuku.pingBinder()) {
                updateState(false);
                return ConnectResult.NO_BINDER;
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                bindUserService();
                updateState(false);
                return bindInFlight || service != null
                        ? ConnectResult.CONNECTING : ConnectResult.ERROR;
            }
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE);
            updateState(false);
            return ConnectResult.PERMISSION_REQUESTED;
        } catch (Throwable e) {
            lastErrorMessage = e.getMessage();
            updateState(false);
            return ConnectResult.ERROR;
        }
    }

    private void bindUserService() {
        if (service != null || bindInFlight) return;
        try {
            // Args construction stays inside the try: merely loading the
            // Shizuku class can throw NoClassDefFoundError when a Shizuku
            // library class is missing, and that is an Error.
            if (serviceArgs == null) {
                serviceArgs = new Shizuku.UserServiceArgs(
                        new ComponentName(appContext.getPackageName(),
                                RoborokService.class.getName()))
                        .daemon(false).processNameSuffix("bot").debuggable(false).version(1);
            }
            bindInFlight = true;
            Shizuku.bindUserService(serviceArgs, serviceConnection);
        } catch (Throwable e) {
            bindInFlight = false;
            lastErrorMessage = e.getMessage();
        }
    }

    // ---- Bot commands (valid only in READY; safe no-ops otherwise) ----

    /** Returns the service's start code, or -1 when not ready / on error. */
    public int startBot(String configJson) {
        IRoborokService svc = service;
        if (svc == null) return -1;
        String binaryPath =
                appContext.getApplicationInfo().nativeLibraryDir + "/libroborok.so";
        try {
            return svc.startBot(configJson, binaryPath);
        } catch (RemoteException e) {
            return -1;
        }
    }

    public void stopBot() {
        IRoborokService svc = service;
        if (svc == null) return;
        try {
            svc.stopBot();
        } catch (RemoteException ignored) {
        }
    }

    public boolean isRunning() {
        IRoborokService svc = service;
        if (svc == null) return false;
        try {
            return svc.isRunning();
        } catch (RemoteException e) {
            return false;
        }
    }

    /** Returns the log tail, or null when not ready / on error. */
    public String tailLog(int maxChars) {
        IRoborokService svc = service;
        if (svc == null) return null;
        try {
            return svc.tailLog(maxChars);
        } catch (RemoteException e) {
            return null;
        }
    }
}
