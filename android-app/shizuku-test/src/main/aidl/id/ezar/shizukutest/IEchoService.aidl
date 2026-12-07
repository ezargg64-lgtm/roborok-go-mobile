package id.ezar.shizukutest;

interface IEchoService {
    // Returns the input prefixed with "echo:".
    String echo(String text);
    // Returns the identity of the process hosting the service:
    // uid, pid, process name, and which constructor the Shizuku
    // server used to instantiate the service class.
    String identity();
    void exit();
}
