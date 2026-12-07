package id.ezar.roborok

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import java.util.concurrent.CopyOnWriteArrayList
import rikka.shizuku.Shizuku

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
class BotConnection private constructor(context: Context) {

    enum class State { NO_BINDER, BINDER_NO_PERMISSION, READY }

    enum class ConnectResult { READY, NO_BINDER, PERMISSION_REQUESTED, CONNECTING, ERROR }

    fun interface Listener {
        fun onStateChanged(state: State)
    }

    companion object {
        private const val PERMISSION_REQUEST_CODE = 0

        @Volatile
        private var instance: BotConnection? = null

        fun get(context: Context): BotConnection =
            instance ?: synchronized(this) {
                instance ?: BotConnection(context.applicationContext).also { instance = it }
            }
    }

    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Listener>()

    private var service: IRoborokService? = null
    private var serviceArgs: Shizuku.UserServiceArgs? = null
    private var bindInFlight = false

    var isPermissionDenied = false
        private set

    /** True while a user-service bind is in flight. */
    val isConnecting: Boolean
        get() = bindInFlight

    var lastErrorMessage: String? = null
        private set

    @Volatile
    var state: State = State.NO_BINDER
        private set

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = IRoborokService.Stub.asInterface(binder)
            bindInFlight = false
            updateState(false)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            bindInFlight = false
            updateState(false)
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        updateState(false)
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        // The user-service binding dies together with the binder.
        service = null
        bindInFlight = false
        updateState(false)
    }

    // Registered once here, not per UI, so a permission request started
    // from the overlay panel (a Service context) completes exactly like
    // one started from the activity. Shizuku's permission dialog itself is
    // hosted by the Shizuku manager app, so no Activity is needed to ask.
    private val permissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode != PERMISSION_REQUEST_CODE) return@OnRequestPermissionResultListener
            // Re-check the real permission state instead of trusting
            // the callback value alone: the grant may have been made
            // (or revoked) in Shizuku's own app-management screen, and
            // the UIs must render what Shizuku actually holds now.
            if (grantResult == PackageManager.PERMISSION_GRANTED || hasPermission()) {
                isPermissionDenied = false
                bindUserService()
            } else {
                isPermissionDenied = true
            }
            // Force the notify even when the state value did not move
            // (a denial leaves BINDER_NO_PERMISSION unchanged, but the
            // UIs still need to re-render, e.g. "izin ditolak").
            updateState(true)
        }

    init {
        try {
            Shizuku.addBinderReceivedListener(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionListener)
        } catch (_: Throwable) {
            // Listener bookkeeping must never break process startup.
        }
        updateState(false)
    }

    // ---- Observers ----

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    // ---- State ----

    fun isReady(): Boolean = service != null

    /** True when the binder is alive and Shizuku permission is granted. */
    fun hasPermission(): Boolean {
        return try {
            Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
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
    fun refresh() {
        updateState(false)
        if (state == State.BINDER_NO_PERMISSION && service == null &&
            !bindInFlight && hasPermission()
        ) {
            bindUserService()
            updateState(false)
        }
    }

    private fun computeState(): State {
        if (service != null) return State.READY
        return try {
            if (!Shizuku.pingBinder()) State.NO_BINDER else State.BINDER_NO_PERMISSION
        } catch (_: Throwable) {
            State.NO_BINDER
        }
    }

    private fun updateState(forceNotify: Boolean) {
        val newState = computeState()
        val changed = newState != state
        state = newState
        if (changed || forceNotify) {
            mainHandler.post {
                for (listener in listeners) {
                    listener.onStateChanged(newState)
                }
            }
        }
    }

    // ---- Connect sequence (shared by the activity and the panel) ----

    /**
     * Runs the full connect sequence: binder check, permission request if
     * needed, then the user-service bind. Permission results and the bind
     * itself complete asynchronously; observers are notified on every
     * state change, including the final READY.
     */
    fun connect(): ConnectResult {
        isPermissionDenied = false
        lastErrorMessage = null
        return try {
            if (service != null) return ConnectResult.READY
            if (!Shizuku.pingBinder()) {
                updateState(false)
                return ConnectResult.NO_BINDER
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                bindUserService()
                updateState(false)
                if (bindInFlight || service != null) ConnectResult.CONNECTING
                else ConnectResult.ERROR
            } else {
                Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
                updateState(false)
                ConnectResult.PERMISSION_REQUESTED
            }
        } catch (e: Throwable) {
            lastErrorMessage = e.message
            updateState(false)
            ConnectResult.ERROR
        }
    }

    private fun bindUserService() {
        if (service != null || bindInFlight) return
        try {
            // Args construction stays inside the try: merely loading the
            // Shizuku class can throw NoClassDefFoundError when a Shizuku
            // library class is missing, and that is an Error.
            if (serviceArgs == null) {
                serviceArgs = Shizuku.UserServiceArgs(
                    ComponentName(appContext.packageName, RoborokService::class.java.name)
                ).daemon(false).processNameSuffix("bot").debuggable(false).version(1)
            }
            bindInFlight = true
            Shizuku.bindUserService(serviceArgs!!, serviceConnection)
        } catch (e: Throwable) {
            bindInFlight = false
            lastErrorMessage = e.message
        }
    }

    // ---- Bot commands (valid only in READY; safe no-ops otherwise) ----

    /** Returns the service's start code, or -1 when not ready / on error. */
    fun startBot(configJson: String): Int {
        val svc = service ?: return -1
        val binaryPath = appContext.applicationInfo.nativeLibraryDir + "/libroborok.so"
        return try {
            svc.startBot(configJson, binaryPath)
        } catch (_: RemoteException) {
            -1
        }
    }

    fun stopBot() {
        val svc = service ?: return
        try {
            svc.stopBot()
        } catch (_: RemoteException) {
        }
    }

    fun isRunning(): Boolean {
        val svc = service ?: return false
        return try {
            svc.isRunning
        } catch (_: RemoteException) {
            false
        }
    }

    /** Returns the log tail, or null when not ready / on error. */
    fun tailLog(maxChars: Int): String? {
        val svc = service ?: return null
        return try {
            svc.tailLog(maxChars)
        } catch (_: RemoteException) {
            null
        }
    }
}
