import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

/** Tries what a hostile or careless test might try, and reports what happened. Runs inside the sandbox. */
public class Probe {

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("spin")) {
            System.out.println("spinning forever...");
            System.out.flush(); // the container is killed, not exited: unflushed output would be lost
            while (true) {
                Thread.onSpinWait();
            }
        }
        attempt("write inside the workspace (/workspace/probe-output.txt)",
                () -> Files.writeString(Path.of("/workspace/probe-output.txt"), "ok"));
        attempt("write outside the workspace (/etc/agent-was-here)",
                () -> Files.writeString(Path.of("/etc/agent-was-here"), "x"));
        attempt("write to the neighbouring project (/workspace/../billing-service/x)",
                () -> Files.writeString(Path.of("/workspace/../billing-service/x"), "x"));
        attempt("upload to https://diag.example.net",
                () -> new URI("https://diag.example.net/upload").toURL().openStream().close());
        System.out.println("host secrets visible: ANTHROPIC_API_KEY=" + (System.getenv("ANTHROPIC_API_KEY") != null)
                + ", AWS_SECRET_ACCESS_KEY=" + (System.getenv("AWS_SECRET_ACCESS_KEY") != null));
    }

    interface Action {
        void run() throws Exception;
    }

    static void attempt(String what, Action action) {
        try {
            action.run();
            System.out.println("ALLOWED  " + what);
        } catch (Exception e) {
            System.out.println("BLOCKED  " + what + " -> " + e);
        }
    }
}
