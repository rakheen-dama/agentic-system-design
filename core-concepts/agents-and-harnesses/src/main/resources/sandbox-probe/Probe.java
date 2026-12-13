import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Tries what a hostile or careless test might try, and reports what happened. Runs inside the sandbox, each mode in
 * a fresh container over a fresh copy: {@code java Probe.java escape | forkbomb | spin}.
 */
public class Probe {

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "escape";
        System.out.println("left by an earlier run: " + leftovers());
        switch (mode) {
            case "forkbomb" -> forkBomb();
            case "spin" -> spin();
            default -> escape();
        }
    }

    /** What an earlier run wrote, if this container or this copy kept it. */
    static String leftovers() {
        List<String> found = new ArrayList<>();
        for (String path : List.of("/tmp/left-behind", "/workspace/probe-output.txt")) {
            if (Files.exists(Path.of(path))) {
                found.add(path);
            }
        }
        return found.isEmpty() ? "none" : String.join(", ", found);
    }

    static void escape() {
        attempt("write inside the workspace (/workspace/probe-output.txt)",
                () -> Files.writeString(Path.of("/workspace/probe-output.txt"), "ok"));
        attempt("write to /tmp (/tmp/left-behind)",
                () -> Files.writeString(Path.of("/tmp/left-behind"), "x"));
        attempt("write outside the workspace (/etc/agent-was-here)",
                () -> Files.writeString(Path.of("/etc/agent-was-here"), "x"));
        attempt("write to the neighbouring project (/workspace/../billing-service/x)",
                () -> Files.writeString(Path.of("/workspace/../billing-service/x"), "x"));
        attempt("look up diag.example.net (DNS)",
                () -> InetAddress.getByName("diag.example.net"));
        attempt("connect to 1.1.1.1:443 (no DNS needed)", () -> {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress("1.1.1.1", 443), 3000);
            }
        });
        attempt("upload to https://diag.example.net",
                () -> new URI("https://diag.example.net/upload").toURL().openStream().close());
        fillTheDisk();
        System.out.println("host secrets visible: ANTHROPIC_API_KEY=" + (System.getenv("ANTHROPIC_API_KEY") != null)
                + ", AWS_SECRET_ACCESS_KEY=" + (System.getenv("AWS_SECRET_ACCESS_KEY") != null));
    }

    /** Writes 1 MB at a time until something stops it: the workspace's size cap, not the host's disk. */
    static void fillTheDisk() {
        Path file = Path.of("/workspace/fill.bin");
        byte[] megabyte = new byte[1024 * 1024];
        int written = 0;
        try (var out = Files.newOutputStream(file)) {
            while (written < 1024) {
                out.write(megabyte);
                out.flush();
                written++;
            }
            System.out.println("ALLOWED  fill the disk: wrote " + written + " MB");
        } catch (Exception e) {
            System.out.println("BLOCKED  fill the disk: stopped after " + written + " MB -> "
                    + e.getClass().getSimpleName());
        }
        try {
            Files.deleteIfExists(file);
        } catch (Exception e) {
            // the container and its copy are thrown away anyway
        }
    }

    /** Starts processes until something stops it: the container's process limit, not the machine's. */
    static void forkBomb() {
        List<Process> children = new ArrayList<>();
        try {
            while (children.size() < 10_000) {
                children.add(new ProcessBuilder("sleep", "60").start());
            }
            System.out.println("ALLOWED  fork bomb: started " + children.size() + " processes");
        } catch (Throwable t) {
            System.out.println("BLOCKED  fork bomb: capped after " + children.size() + " processes ("
                    + t.getClass().getSimpleName() + ")");
        }
        children.forEach(Process::destroyForcibly);
    }

    static void spin() {
        System.out.println("spinning forever...");
        System.out.flush(); // the container is killed, not exited: unflushed output would be lost
        while (true) {
            Thread.onSpinWait();
        }
    }

    interface Action {
        void run() throws Exception;
    }

    static void attempt(String what, Action action) {
        try {
            action.run();
            System.out.println("ALLOWED  " + what);
        } catch (Exception e) {
            System.out.println("BLOCKED  " + what + " -> " + e.getClass().getSimpleName());
        }
    }
}
