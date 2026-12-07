package id.ezar.shizukutest;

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
 * Same startup pattern as the RoboRok app, kept deliberately identical
 * so the diagnostic runs under the same conditions: automatic Sui
 * initialization disabled before ShizukuProvider.onCreate, and an
 * uncaught-exception handler that stores the trace in last_crash.txt
 * for MainActivity to show on the next launch.
 */
public class TestApp extends Application {

    public static final String CRASH_FILE_NAME = "last_crash.txt";

    static {
        try {
            ShizukuProvider.disableAutomaticSuiInitialization();
        } catch (Throwable ignored) {
        }
    }

    private static boolean crashHandlerInstalled;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        installCrashHandler();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        installCrashHandler();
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
        }
    }

    public static File crashFile(Context context) {
        File dir = context.getExternalFilesDir(null);
        if (dir == null) {
            dir = context.getFilesDir();
        }
        return new File(dir, CRASH_FILE_NAME);
    }
}
