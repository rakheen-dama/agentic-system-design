import java.io.*; import java.nio.charset.StandardCharsets; import java.nio.file.*; import java.time.Duration; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*; import java.util.function.*;

/** Throwaway: the plan's Conversation and DockerSandbox, without a JSON library (messages are matched as text). */
class Sketch {
    enum End { FINISHED, FAILED, TIME_LIMIT, CALL_LIMIT, MESSAGE_TOO_LONG, NOT_THE_PROTOCOL, ENDED_ITSELF, NO_SANDBOX }
    static final int LINE = 32_000;

    /** One line of at most LINE bytes; null at the end of the stream; throws if longer. */
    static String line(InputStream in) throws IOException {
        var buffer = new ByteArrayOutputStream();
        for (int b; (b = in.read()) != -1; ) {
            if (b == '\n') return buffer.toString(StandardCharsets.UTF_8);
            if (buffer.size() == LINE) throw new TooLong();
            buffer.write(b);
        }
        return null;                                  // a cut-off last line is no message
    }
    static class TooLong extends IOException { }

    record Ended(End end, String message, long startMs, long ms, int calls) { }

    static Ended talk(InputStream from, OutputStream to, String job, UnaryOperator<String> door, int maxCalls, long t0) {
        long ready = -1; int calls = 0;
        try {
            for (String line; (line = line(from)) != null; ) {
                if (line.equals("{\"ready\": true}") && ready < 0) { ready = ms(t0); say(to, job); }
                else if (ready >= 0 && line.startsWith("{\"call\"")) { if (++calls > maxCalls) return new Ended(End.CALL_LIMIT, "", ready, ms(t0), calls); say(to, door.apply(line)); }
                else if (ready >= 0 && line.startsWith("{\"printed\"")) return new Ended(line.contains("\"failed\"") ? End.FAILED : End.FINISHED, line, ready, ms(t0), calls);
                else return new Ended(End.NOT_THE_PROTOCOL, line.substring(0, Math.min(60, line.length())), ready, ms(t0), calls);
            }
        } catch (TooLong e) { return new Ended(End.MESSAGE_TOO_LONG, "", ready, ms(t0), calls); }
        catch (IOException e) { /* the other end is gone */ }
        return new Ended(ready < 0 ? End.NO_SANDBOX : End.ENDED_ITSELF, "", ready, ms(t0), calls);
    }
    static void say(OutputStream to, String text) throws IOException { to.write((text + "\n").getBytes(StandardCharsets.UTF_8)); to.flush(); }
    static long ms(long t0) { return (System.nanoTime() - t0) / 1_000_000; }

    static Ended run(String program, String runner, UnaryOperator<String> door, int limitS) throws Exception {
        String name = "asd-code-execution-" + UUID.randomUUID();
        var cmd = new ArrayList<>(List.of("docker", "run", "--rm", "--interactive", "--name", name, "--label", "asd.code-execution", "--pull", "never", "--network", "none", "--read-only", "--ipc", "none", "--log-driver", "none", "--cap-drop", "ALL", "--security-opt", "no-new-privileges", "--user", "65534:65534", "--pids-limit", "32", "--memory", "256m", "--memory-swap", "256m", "--cpus", "1"));
        cmd.addAll(List.of("python:3.14.11-slim-trixie@sha256:6d1ef73b35eb9aa9e2e268517bc82e2e8ec7a74dbac397b46c70b020331084d0", "timeout", "-s", "KILL", "" + (limitS + 5), "python3", "-I", "-c", runner));
        long t0 = System.nanoTime();
        Process cli = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        String job = "{\"stubs\": " + quote("def list_deliveries(week):\n    return call_tool('list_deliveries', {'week': week})\n") + ", \"program\": " + quote(program) + "}";
        var talk = new FutureTask<>(() -> talk(cli.getInputStream(), cli.getOutputStream(), job, door, 500, t0));
        Thread.ofVirtual().start(talk);
        try { return talk.get(limitS, TimeUnit.SECONDS); }
        catch (TimeoutException e) { return new Ended(End.TIME_LIMIT, "", -1, ms(t0), -1); }
        finally {
            new ProcessBuilder("docker", "rm", "--force", name).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor(30, TimeUnit.SECONDS);
            cli.destroyForcibly();                    // closes both pipes: a talk that is stuck in read or write ends
            talk.cancel(true);
        }
    }
    static String quote(String s) { return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + '"'; }

    public static void main(String[] a) throws Exception {
        String runner = Files.readString(Path.of("runner.py"));
        String big = "{\"result\": \"" + "r".repeat(300_000) + "\"}";
        var programs = new LinkedHashMap<String, String>();
        programs.put("hello", "print(list_deliveries(1))");
        programs.put("never reads", "import os, json\nfd = [f for f in range(3, 10) if os.path.exists(f'/proc/self/fd/{f}')]\nfor f in fd:\n    try: os.write(f, b'{\"call\": \"list_deliveries\", \"arguments\": {}}\\n' * 50)\n    except OSError: pass\nimport time\ntime.sleep(99)");
        programs.put("spins", "while True: pass");
        programs.put("floods calls", "while True: list_deliveries(1)");
        programs.put("long line", "import os\nfor f in range(3, 10):\n    try: os.write(f, b'z' * 200_000)\n    except OSError: pass");
        programs.put("exits", "import os\nos._exit(0)");
        programs.put("memory", "x = []\nwhile True: x.append(bytearray(10_000_000))");
        programs.put("says ready again", "import os\nfor f in range(3, 10):\n    try: os.write(f, b'{\"ready\": true}\\n')\n    except OSError: pass");
        for (var p : programs.entrySet()) {
            var e = run(p.getValue(), runner, l -> p.getKey().equals("never reads") ? big : "{\"result\": 1}", 5);
            System.out.printf("%-18s %s calls=%d start=%d total=%d %s%n", p.getKey(), e.end, e.calls, e.startMs, e.ms, e.message);
        }
        var pool = Executors.newVirtualThreadPerTaskExecutor(); var ends = new ConcurrentHashMap<End, AtomicInteger>();
        for (int i = 0; i < 12; i++) { int n = i; pool.submit(() -> { var e = run(n % 2 == 0 ? "print(list_deliveries(1))" : "while True: pass", runner, l -> "{\"result\": 1}", 5); ends.computeIfAbsent(e.end, k -> new AtomicInteger()).incrementAndGet(); return null; }); }
        pool.close(); System.out.println("12 at once: " + ends);
        System.out.println("threads left: " + Thread.getAllStackTraces().size());
    }
}
