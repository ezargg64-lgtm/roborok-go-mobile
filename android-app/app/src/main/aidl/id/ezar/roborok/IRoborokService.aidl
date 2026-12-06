package id.ezar.roborok;

interface IRoborokService {
    // Starts the bot with the given config.json content; binaryPath is the
    // absolute path of the bundled Go executable. Returns 0 on success,
    // 1 if already running, -1 on error.
    int startBot(String configJson, String binaryPath);
    void stopBot();
    boolean isRunning();
    String tailLog(int maxChars);
    void exit();
}
