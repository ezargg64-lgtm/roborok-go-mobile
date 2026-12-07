package id.ezar.shizukutest;

import android.content.Context;
import android.os.Process;

import java.io.FileInputStream;

/**
 * Trivial Shizuku user service used only for diagnosis. It is written
 * exactly per the Shizuku 13.1.5 server contract
 * (rikka.shizuku.server.UserService.create in server-shared):
 *
 *   1. The server loads this class with the package class loader of a
 *      package context it creates for the app.
 *   2. It first tries the PUBLIC constructor with a single Context
 *      parameter; any ReflectiveOperationException (including the
 *      constructor body throwing) silently falls back to the PUBLIC
 *      no-arg constructor.
 *   3. If both fail, create() returns null and the starter process
 *      exits without ever notifying the client.
 *
 * Both constructors are provided on purpose: identity() reports which
 * one the server actually used on this device.
 */
public class EchoService extends IEchoService.Stub {

    private final String ctorUsed;

    public EchoService() {
        this.ctorUsed = "no-arg";
    }

    public EchoService(Context context) {
        this.ctorUsed = "Context";
    }

    @Override
    public String echo(String text) {
        return "echo:" + text;
    }

    @Override
    public String identity() {
        return "uid=" + Process.myUid()
                + " pid=" + Process.myPid()
                + " process=" + processName()
                + " ctor=" + ctorUsed;
    }

    @Override
    public void exit() {
        System.exit(0);
    }

    private static String processName() {
        try {
            byte[] buf = new byte[256];
            int n;
            try (FileInputStream in = new FileInputStream("/proc/self/cmdline")) {
                n = in.read(buf);
            }
            if (n <= 0) return "?";
            int end = 0;
            while (end < n && buf[end] != 0) end++;
            return new String(buf, 0, end, "UTF-8");
        } catch (Throwable e) {
            return "?";
        }
    }
}
