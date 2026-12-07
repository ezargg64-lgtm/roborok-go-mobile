package id.ezar.roborok

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku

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
class BotConnection private constructor(context: Context) {

    enum class State { NO_BINDER, BINDER_NO_PERMISSION, READY }

    enum class ConnectResult { READY, NO_BINDER, PERMISSION_REQUESTED, CONNECTING, ERROR }

    fun interface Listener {
        fun onStateChanged(state: State)
    }

    companion object {
        private const val PERMISSION_REQUEST_CODE = 0

        private const val WORK_DIR = "/data/local/tmp/roborok"
        private const val CONFIG_PATH = "$WORK_DIR/config.json"

        // The old user service ran the bot with the inherited environment
        // plus this PATH override; newProcess replaces the environment
        // wholesale, so PATH is the one variable we pass explicitly.
        private val SHELL_ENV = arrayOf("PATH=/system/bin:/system/xbin")
        private const val LOG_CAP_CHARS = 64 * 1024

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

    var isPermissionDenied = false
        private set

    private var permissionRequestInFlight = false

    /** True while a permission request is waiting for the user's answer. */
    val isConnecting: Boolean
        get() = permissionRequestInFlight

    var lastErrorMessage: String? = null
        private set

    @Volatile
    var state: State = State.NO_BINDER
        private set

    // The bot process, executed by the Shizuku server. botStdin is the
    // stream feeding the process's stdin; it is deliberately kept open
    // for the process's whole lifetime (the old user-service design held
    // the same pipe open), and closed only by stopBot().
    private var botProcess: IRemoteProcess? = null
    private var botStdin: OutputStream? = null
    private val logBuffer = StringBuilder()

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        updateState(false)
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        // The bot process was a child of the dead server; its binder is
        // gone with it. Drop the references so isRunning() reports false
        // instead of throwing at a dead binder forever.
        botProcess = null
        botStdin = null
        updateState(false)
    }

    // Registered once here, not per UI, so a permission request started
    // from the overlay panel (a Service context) completes exactly like
    // one started from the activity. Shizuku's permission dialog itself is
    // hosted by the Shizuku manager app, so no Activity is needed to ask.
    private val permissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode != PERMISSION_REQUEST_CODE) return@OnRequestPermissionResultListener
            permissionRequestInFlight = false
            // Re-check the real permission state instead of trusting
            // the callback value alone: the grant may have been made
            // (or revoked) in Shizuku's own app-management screen, and
            // the UIs must render what Shizuku actually holds now.
            isPermissionDenied = !(grantResult == PackageManager.PERMISSION_GRANTED
                || hasPermission())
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

    /** READY means exactly: binder received + permission granted. */
    fun isReady(): Boolean = hasPermission()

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
     * This is also what completes a connection the user authorized
     * elsewhere: a grant made in Shizuku's own app-management screen
     * produces no callback here, but the next refresh() recomputes the
     * state from checkSelfPermission() and lands on READY. It never
     * triggers a permission request; asking stays in connect().
     */
    fun refresh() {
        updateState(false)
    }

    private fun computeState(): State {
        return try {
            if (!Shizuku.pingBinder()) return State.NO_BINDER
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                State.READY
            } else {
                State.BINDER_NO_PERMISSION
            }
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
     * Runs the connect sequence: binder check, then the permission
     * request if needed. There is no bind step anymore — READY is
     * reached the moment the permission lands, which the permission
     * listener reports to observers.
     */
    fun connect(): ConnectResult {
        isPermissionDenied = false
        lastErrorMessage = null
        return try {
            if (!Shizuku.pingBinder()) {
                updateState(false)
                return ConnectResult.NO_BINDER
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                updateState(false)
                ConnectResult.READY
            } else {
                permissionRequestInFlight = true
                Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
                updateState(false)
                ConnectResult.PERMISSION_REQUESTED
            }
        } catch (e: Throwable) {
            permissionRequestInFlight = false
            lastErrorMessage = describe(e)
            updateState(false)
            ConnectResult.ERROR
        }
    }

    // ---- Remote process plumbing ----

    /**
     * The one transport primitive: ask the Shizuku server to execute a
     * command as shell uid. This is the call the private
     * Shizuku.newProcess wraps; we reach the same IShizukuService
     * method through the public Shizuku.getBinder().
     */
    private fun newProcess(cmd: Array<String>, env: Array<String>?, dir: String?): IRemoteProcess {
        val binder: IBinder = Shizuku.getBinder()
            ?: throw IllegalStateException("binder Shizuku belum diterima")
        val service = IShizukuService.Stub.asInterface(binder)
        return service.newProcess(cmd, env, dir)
            ?: throw IllegalStateException("server Shizuku mengembalikan proses null")
    }

    private fun inputOf(pfd: ParcelFileDescriptor): InputStream =
        ParcelFileDescriptor.AutoCloseInputStream(pfd)

    private fun outputOf(pfd: ParcelFileDescriptor): OutputStream =
        ParcelFileDescriptor.AutoCloseOutputStream(pfd)

    private fun readFully(input: InputStream): String {
        input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val n = stream.read(buffer)
                if (n == -1) break
                out.write(buffer, 0, n)
            }
            return out.toString(StandardCharsets.UTF_8.name())
        }
    }

    private fun describe(e: Throwable): String {
        val msg = e.message
        return e.javaClass.simpleName + (if (msg != null) ": $msg" else "")
    }

    // ---- Log buffer (what tailLog serves; the UIs poll it) ----

    private fun appendLog(line: String) {
        synchronized(logBuffer) {
            logBuffer.append(line).append('\n')
            if (logBuffer.length > LOG_CAP_CHARS) {
                val cut = logBuffer.indexOf("\n", logBuffer.length - LOG_CAP_CHARS)
                if (cut >= 0) {
                    logBuffer.delete(0, cut + 1)
                }
            }
        }
    }

    /** Copies one stream of the bot process into the log, line by line. */
    private fun pumpStream(process: IRemoteProcess, stdout: Boolean) {
        val thread = Thread({
            try {
                val reader = BufferedReader(InputStreamReader(
                    inputOf(if (stdout) process.inputStream else process.errorStream),
                    StandardCharsets.UTF_8))
                while (true) {
                    val line = reader.readLine() ?: break
                    appendLog(line)
                }
            } catch (_: Throwable) {
                // Stream closed by stopBot() or a dead binder: the
                // watcher thread reports the process exit itself.
            }
        }, if (stdout) "roborok-log-stdout" else "roborok-log-stderr")
        thread.isDaemon = true
        thread.start()
    }

    /** Notes the bot's exit in the log once it ends, however it ends. */
    private fun watchExit(process: IRemoteProcess) {
        val thread = Thread({
            try {
                val code = process.waitFor()
                appendLog("Proses bot berakhir, exit=$code.")
            } catch (e: Throwable) {
                appendLog("Proses bot terputus: " + describe(e))
            }
            synchronized(this) {
                if (botProcess === process) {
                    botProcess = null
                    botStdin = null
                }
            }
        }, "roborok-exit-watch")
        thread.isDaemon = true
        thread.start()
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
    fun startBot(configJson: String): Int {
        if (isRunning()) return 1
        if (!isReady()) {
            lastErrorMessage = "Shizuku belum siap (binder/izin belum lengkap)"
            appendLog("Gagal memulai bot: $lastErrorMessage")
            return -1
        }
        return try {
            // 1. Setup: create the work dir, write the config via stdin.
            val setup = newProcess(
                arrayOf("/system/bin/sh", "-c",
                    "mkdir -p $WORK_DIR && cat > $CONFIG_PATH"),
                SHELL_ENV, null)
            val setupIn = outputOf(setup.outputStream)
            setupIn.write(configJson.toByteArray(StandardCharsets.UTF_8))
            setupIn.flush()
            setupIn.close()
            val finished = setup.waitForTimeout(15, "SECONDS")
            val setupExit = if (finished) setup.exitValue() else -1
            val setupOut = readFully(inputOf(setup.inputStream))
            val setupErr = readFully(inputOf(setup.errorStream))
            if (!finished || setupExit != 0) {
                throw IllegalStateException(
                    "setup config gagal (exit=$setupExit)" +
                        (if (setupErr.isNotBlank()) ": ${setupErr.trim()}" else "") +
                        (if (setupOut.isNotBlank()) " / ${setupOut.trim()}" else ""))
            }

            // 2. Launch: the Go binary, stdin held open for its lifetime.
            val binaryPath =
                appContext.applicationInfo.nativeLibraryDir + "/libroborok.so"
            val process = newProcess(arrayOf(binaryPath), SHELL_ENV, WORK_DIR)
            val stdin = outputOf(process.outputStream)
            synchronized(this) {
                botProcess = process
                botStdin = stdin
            }
            pumpStream(process, true)
            pumpStream(process, false)
            watchExit(process)
            lastErrorMessage = null
            appendLog("Bot dimulai (proses dijalankan server Shizuku).")
            0
        } catch (e: Throwable) {
            lastErrorMessage = describe(e)
            appendLog("Gagal memulai bot: $lastErrorMessage")
            synchronized(this) {
                botProcess = null
                botStdin = null
            }
            -1
        }
    }

    /** Stops the bot: close its stdin first, then destroy the process. */
    fun stopBot() {
        val process: IRemoteProcess?
        val stdin: OutputStream?
        synchronized(this) {
            process = botProcess
            stdin = botStdin
            botProcess = null
            botStdin = null
        }
        if (stdin != null) {
            try {
                stdin.close()
            } catch (_: Throwable) {
            }
        }
        if (process != null) {
            try {
                process.destroy()
            } catch (_: Throwable) {
            }
        }
    }

    fun isRunning(): Boolean {
        val process = synchronized(this) { botProcess } ?: return false
        return try {
            process.alive()
        } catch (_: Throwable) {
            false
        }
    }

    /** Returns the tail of the bot log ("(log kosong)" while empty). */
    fun tailLog(maxChars: Int): String {
        synchronized(logBuffer) {
            if (logBuffer.isEmpty()) return "(log kosong)"
            if (logBuffer.length <= maxChars) return logBuffer.toString()
            return logBuffer.substring(logBuffer.length - maxChars)
        }
    }
}
