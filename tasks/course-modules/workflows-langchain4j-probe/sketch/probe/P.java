package com.agenticsystemdesign.workflows;

import com.agenticsystemdesign.workflows.metered.*;
import dev.langchain4j.model.chat.*;
import dev.langchain4j.model.ollama.OllamaChatModel;
import java.time.Duration;
import java.util.*;

/** What the probes share: the client as the app would build it, and a run per case. */
public class P {
    static int runs;
    static final Map<String, OllamaChatModel> CLIENTS = new java.util.concurrent.ConcurrentHashMap<>(); // one client for the app, a meter for each run
    public static OllamaChatModel ollama(String url) {
        return OllamaChatModel.builder().baseUrl(url).modelName("qwen3.5:4b").think(false).numCtx(8192)
                .timeout(Duration.ofSeconds(60)).maxRetries(0)
                .supportedCapabilities(Set.of(Capability.RESPONSE_FORMAT_JSON_SCHEMA)).build();
    }
    public static Run run() { return new Run("run-" + ++runs, 0.02, 20, Duration.ofMinutes(3)); }
    public static MeteredModel model(Run run) { return model(run, "http://localhost:11434"); }
    public static MeteredModel model(Run run, String url) {
        return new MeteredModel(CLIENTS.computeIfAbsent(url, P::ollama), run, new MeteredModel.Price(0.10, 0.50), Duration.ofSeconds(60));
    }
    public static String agents(Run run) { return run.trace().stream().map(e -> String.valueOf(e.get("agent"))).toList().toString(); }
    public static long sum(Run run, String key, String agent) {
        return run.trace().stream().filter(e -> agent == null || e.get("agent").equals(agent)).mapToLong(e -> e.get(key) instanceof Number n ? n.longValue() : 0).sum();
    }
    public static String line(Object text) { return String.valueOf(text).replaceAll("\\s+", " "); }
    public static String bill(Run run) { return "calls %d, read %d, written %d, %d ms, $%.6f".formatted(run.totals().calls(), sum(run, "input", null), sum(run, "output", null), sum(run, "ms", null), run.totals().costUsd()); }
    public static void check(String name, boolean holds, Object detail) { System.out.println((holds ? "ok    " : "RED   ") + name + (holds ? "" : "   <- " + line(detail))); }
    /** A server that sends its headers and then nothing, for requests that contain a word; it answers the others. */
    public static String hangs(String word, String answer, Set<String> hungUp) throws Exception {
        var socket = new java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"));
        Thread.ofVirtual().start(() -> { while (true) try { var k = socket.accept(); Thread.ofVirtual().start(() -> { try (k) {
            var in = k.getInputStream(); byte[] b = new byte[65536]; String q = ""; while (!q.contains("\"think\"")) q += new String(b, 0, in.read(b));
            byte[] body = Stub.says(answer).body().getBytes(); var o = k.getOutputStream();
            o.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + body.length + "\r\n\r\n").getBytes()); o.flush();
            if (q.contains(word)) { while (in.read() != -1) { } hungUp.add(word); } else { o.write(body); o.flush(); } } catch (Exception e) { } }); } catch (Exception e) { return; } });
        return "http://127.0.0.1:" + socket.getLocalPort();
    }
}
