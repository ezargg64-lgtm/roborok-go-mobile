package id.ezar.roborok;

import android.app.Application;
import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import rikka.shizuku.ShizukuProvider;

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
public class RoborokApp extends Application {

    public static final String CRASH_FILE_NAME = "last_crash.txt";

    static {
        // Must run before ShizukuProvider.onCreate; the Application class is
        // loaded before any provider is created, so a static block is the
        // earliest hook available.
        try {
            ShizukuProvider.disableAutomaticSuiInitialization();
        } catch (Throwable ignored) {
        }
    }

    private static boolean crashHandlerInstalled;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        // attachBaseContext runs before ContentProviders are created, so the
        // handler also covers crashes inside provider startup.
        installCrashHandler();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        installCrashHandler();
        // Create the shared Shizuku connection owner now so its binder and
        // permission listeners are registered from process start, whichever
        // UI (activity or overlay) the process was started for. It does not
        // bind anything yet; connecting stays an explicit user action.
        try {
            BotConnection.get(this);
        } catch (Throwable ignored) {
        }
    }

    private void installCrashHandler() {
        if (crashHandlerInstalled) return;
        crashHandlerInstalled = true;
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            writeCrashReport(error);
            if (previous != null) {
                previous.uncaughtException(thread, error);
            }
        });
    }

    private void writeCrashReport(Throwable error) {
        try {
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println("Waktu: " + new SimpleDateFormat(
                    "yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));
            pw.println("Thread: " + Thread.currentThread().getName());
            pw.println();
            error.printStackTrace(pw);
            pw.flush();
            File file = crashFile(this);
            try (FileOutputStream out = new FileOutputStream(file, false)) {
                out.write(sw.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
            // The reporter must never make a crash worse.
        }
    }

    /** Location of the stored crash report (external files dir, internal fallback). */
    public static File crashFile(Context context) {
        File dir = context.getExternalFilesDir(null);
        if (dir == null) {
            dir = context.getFilesDir();
        }
        return new File(dir, CRASH_FILE_NAME);
    }
}
