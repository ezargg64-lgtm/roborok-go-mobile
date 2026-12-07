package id.ezar.roborok

import android.app.Application
import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import rikka.shizuku.ShizukuProvider

/**
 * Application entry point. Two jobs, both before anything else can run:
 *
 * 1. Disable Shizuku's automatic Sui initialization. ShizukuProvider.onCreate
 *    (which Android runs before any activity) otherwise calls Sui.init(),
 *    which does reflection on android.os.ServiceManager plus a raw binder
 *    transact against ActivityManager. That path is only needed for the
 *    Magisk-based Sui backend, which RoboRok never uses, and any failure in
 *    it kills the process before the home screen can appear. Disabling it
 *    removes the whole path from app startup.
 *
 * 2. Install a crash reporter. Any uncaught exception is written to
 *    last_crash.txt in the app-specific files dir; MainActivity shows the
 *    stored trace on the next launch ("Laporan error terakhir") so the user
 *    can screenshot it, then clears the file.
 */
class RoborokApp : Application() {

    companion object {
        const val CRASH_FILE_NAME = "last_crash.txt"

        init {
            // Must run before ShizukuProvider.onCreate; the Application
            // class is loaded before any provider is created, so a static
            // initializer is the earliest hook available.
            try {
                ShizukuProvider.disableAutomaticSuiInitialization()
            } catch (_: Throwable) {
            }
        }

        private var crashHandlerInstalled = false

        /** Location of the stored crash report (external files dir, internal fallback). */
        fun crashFile(context: Context): File {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            return File(dir, CRASH_FILE_NAME)
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // attachBaseContext runs before ContentProviders are created, so the
        // handler also covers crashes inside provider startup.
        installCrashHandler()
    }

    override fun onCreate() {
        super.onCreate()
        installCrashHandler()
        // Create the shared Shizuku connection owner now so its binder and
        // permission listeners are registered from process start, whichever
        // UI (activity or overlay) the process was started for. It does not
        // bind anything yet; connecting stays an explicit user action.
        try {
            BotConnection.get(this)
        } catch (_: Throwable) {
        }
    }

    private fun installCrashHandler() {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            writeCrashReport(error)
            previous?.uncaughtException(thread, error)
        }
    }

    private fun writeCrashReport(error: Throwable) {
        try {
            val sw = StringWriter()
            val pw = PrintWriter(sw)
            pw.println(
                "Waktu: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            )
            pw.println("Thread: " + Thread.currentThread().name)
            pw.println()
            error.printStackTrace(pw)
            pw.flush()
            FileOutputStream(crashFile(this), false).use { out ->
                out.write(sw.toString().toByteArray(StandardCharsets.UTF_8))
            }
        } catch (_: Throwable) {
            // The reporter must never make a crash worse.
        }
    }
}
