package id.ezar.roborok

import java.io.File
import kotlin.system.exitProcess

/**
 * Runs inside the Shizuku user-service process, which holds shell (ADB-level)
 * privileges. It launches the bundled Go bot binary; the bot then talks to
 * the game directly with `input`, `screencap`, `am`, etc. (its "local" mode).
 */
class RoborokService : IRoborokService.Stub() {

    private var process: Process? = null

    private val workDir = File("/data/local/tmp/roborok")
    private val logFile = File(workDir, "bot.log")

    override fun startBot(configJson: String, binaryPath: String): Int {
        if (process?.isAlive == true) return 1
        return try {
            workDir.mkdirs()
            File(workDir, "config.json").writeText(configJson)
            val pb = ProcessBuilder(binaryPath)
                .directory(workDir)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile))
            // Make sure the Android shell tools resolve.
            val env = pb.environment()
            env["PATH"] = "/system/bin:/system/xbin:" + (env["PATH"] ?: "")
            process = pb.start()
            0
        } catch (e: Exception) {
            try {
                logFile.appendText("RoboRok service failed to start bot: ${e}\n")
            } catch (_: Exception) {
            }
            -1
        }
    }

    override fun stopBot() {
        process?.let {
            it.destroy()
            try {
                it.waitFor()
            } catch (_: InterruptedException) {
            }
        }
        process = null
    }

    override fun isRunning(): Boolean = process?.isAlive == true

    override fun tailLog(maxChars: Int): String {
        return try {
            if (!logFile.exists()) return "(log kosong)"
            val text = logFile.readText()
            if (text.length <= maxChars) text else text.substring(text.length - maxChars)
        } catch (e: Exception) {
            "(gagal membaca log: $e)"
        }
    }

    fun destroy() {
        stopBot()
    }

    override fun exit() {
        stopBot()
        exitProcess(0)
    }
}
