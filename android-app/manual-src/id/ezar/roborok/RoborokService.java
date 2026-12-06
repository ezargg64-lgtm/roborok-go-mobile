package id.ezar.roborok;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Runs inside the Shizuku user-service process, which holds shell (ADB-level)
 * privileges. It launches the bundled Go bot binary; the bot then talks to
 * the game directly with `input`, `screencap`, `am`, etc. (its "local" mode).
 */
public class RoborokService extends IRoborokService.Stub {

    private Process process;

    private final File workDir = new File("/data/local/tmp/roborok");
    private final File logFile = new File(workDir, "bot.log");

    @Override
    public int startBot(String configJson, String binaryPath) {
        if (process != null && process.isAlive()) return 1;
        try {
            workDir.mkdirs();
            Files.write(new File(workDir, "config.json").toPath(),
                    configJson.getBytes(StandardCharsets.UTF_8));
            ProcessBuilder pb = new ProcessBuilder(binaryPath)
                    .directory(workDir)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile));
            // Make sure the Android shell tools resolve.
            java.util.Map<String, String> env = pb.environment();
            String oldPath = env.get("PATH");
            env.put("PATH", "/system/bin:/system/xbin:" + (oldPath == null ? "" : oldPath));
            process = pb.start();
            return 0;
        } catch (Exception e) {
            try {
                Files.write(logFile.toPath(),
                        ("RoboRok service failed to start bot: " + e + "\n")
                                .getBytes(StandardCharsets.UTF_8),
                        java.nio.file.StandardOpenOption.CREATE,
                        java.nio.file.StandardOpenOption.APPEND);
            } catch (Exception ignored) {
            }
            return -1;
        }
    }

    @Override
    public void stopBot() {
        if (process != null) {
            process.destroy();
            try {
                process.waitFor();
            } catch (InterruptedException ignored) {
            }
        }
        process = null;
    }

    @Override
    public boolean isRunning() {
        return process != null && process.isAlive();
    }

    @Override
    public String tailLog(int maxChars) {
        try {
            if (!logFile.exists()) return "(log kosong)";
            String text = new String(Files.readAllBytes(logFile.toPath()), StandardCharsets.UTF_8);
            if (text.length() <= maxChars) return text;
            return text.substring(text.length() - maxChars);
        } catch (IOException e) {
            return "(gagal membaca log: " + e + ")";
        }
    }

    public void destroy() {
        stopBot();
    }

    @Override
    public void exit() {
        stopBot();
        System.exit(0);
    }
}
