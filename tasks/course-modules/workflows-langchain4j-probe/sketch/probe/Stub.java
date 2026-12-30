package com.agenticsystemdesign.workflows;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;

/** An Ollama that answers what it is told to, and keeps what it was sent. */
public class Stub implements AutoCloseable {
    public record Reply(int status, String body, long delayMs) { }
    public final List<String> got = new CopyOnWriteArrayList<>();
    public volatile Function<String, Reply> answer;
    private final HttpServer server;

    public Stub(Function<String, Reply> answer) throws Exception {
        this.answer = answer;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 50);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", x -> {
            String sent = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8); got.add(sent);
            try { Reply r = this.answer.apply(sent); Thread.sleep(r.delayMs); byte[] o = r.body.getBytes(StandardCharsets.UTF_8);
                x.getResponseHeaders().add("Content-Type", "application/json"); x.sendResponseHeaders(r.status, o.length); x.getResponseBody().write(o); x.close(); } catch (Exception e) { x.close(); }
        });
        server.start();
    }
    public String url() { return "http://127.0.0.1:" + server.getAddress().getPort(); }
    public static Reply says(String text) { return says(text, "stop", 0); }
    public static Reply says(String text, String done, long delayMs) { return new Reply(200, "{\"model\":\"m\",\"message\":{\"role\":\"assistant\",\"content\":" + q(text) + "},\"done\":true,\"done_reason\":\"" + done + "\",\"prompt_eval_count\":100,\"eval_count\":10}", delayMs); }
    public static Reply calls(String tool, String args) { return new Reply(200, "{\"model\":\"m\",\"message\":{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"" + tool + "\",\"arguments\":" + args + "}}]},\"done\":true,\"done_reason\":\"stop\",\"prompt_eval_count\":100,\"eval_count\":10}", 0); }
    public static Reply fails(int status) { return new Reply(status, "{\"error\":\"provider words sk-made-up-key\"}", 0); }
    /** Answers one after the other; the last one stays. */
    public static Function<String, Reply> inTurn(Reply... replies) { Deque<Reply> left = new ConcurrentLinkedDeque<>(List.of(replies)); return sent -> left.size() > 1 ? left.poll() : left.peek(); }
    static String q(String s) { return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""; }
    @Override public void close() { server.stop(0); }
}
