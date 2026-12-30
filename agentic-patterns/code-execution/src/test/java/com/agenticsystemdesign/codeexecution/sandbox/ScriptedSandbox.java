package com.agenticsystemdesign.codeexecution.sandbox;

import com.agenticsystemdesign.codeexecution.tools.Door;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plays the container without Docker or Python: a program is a piece of Java that speaks through the real
 * {@link Conversation}, over two pipes. Programs run in the order in which they were added.
 */
public final class ScriptedSandbox implements Sandbox {

    /** What a program can do: call a tool, end, or write whatever it likes. */
    public interface Program {

        void run(Container container) throws IOException;
    }

    public static final class Container {

        private static final JsonMapper JSON = JsonMapper.builder().build();
        private final OutputStream toApp;
        private final BufferedReader fromApp;

        private Container(OutputStream toApp, InputStream fromApp) {
            this.toApp = toApp;
            this.fromApp = new BufferedReader(new InputStreamReader(fromApp, StandardCharsets.UTF_8));
        }

        /** @return the app's whole answer: a result or a refusal */
        public JsonNode call(String name, Object arguments) throws IOException {
            send(Map.of("call", name, "arguments", arguments));
            return hear();
        }

        /** The last message of a program that came to its end. */
        public void print(String text) throws IOException {
            sendRaw("{\"printed\": " + JSON.writeValueAsString(text) + ", \"error\": null, \"line\": null}\n");
        }

        public void fail(String error, Integer line) throws IOException {
            sendRaw("{\"printed\": \"\", \"error\": " + JSON.writeValueAsString(error) + ", \"line\": " + line + "}\n");
        }

        public void send(Object message) throws IOException {
            sendRaw(JSON.writeValueAsString(message) + "\n");
        }

        public void sendRaw(String text) throws IOException {
            sendRaw(text.getBytes(StandardCharsets.UTF_8));
        }

        public void sendRaw(byte[] bytes) throws IOException {
            toApp.write(bytes);
            toApp.flush();
        }

        JsonNode hear() throws IOException {
            return JSON.readTree(fromApp.readLine());
        }

        /** Until the app hangs up. */
        public void sleep() throws IOException {
            while (fromApp.read() != -1) { }
        }
    }

    private final Deque<Program> programs = new ArrayDeque<>();
    /** The texts that ran, in order. */
    public final List<String> ran = new ArrayList<>();
    private Duration toStart = Duration.ofSeconds(5);
    private Duration toRun = Duration.ofSeconds(5);
    private Duration start = Duration.ZERO;
    private boolean isReady = true;

    public ScriptedSandbox then(Program program) {
        programs.add(program);
        return this;
    }

    public ScriptedSandbox within(Duration toStart, Duration toRun) {
        this.toStart = toStart;
        this.toRun = toRun;
        return this;
    }

    public ScriptedSandbox readyAfter(Duration time) {
        start = time;
        return this;
    }

    public ScriptedSandbox neverReady() {
        isReady = false;
        return this;
    }

    @Override
    public Ended run(String functions, String program, Door door) {
        ran.add(program);
        try (PipedInputStream app = new PipedInputStream(1 << 17);
             PipedOutputStream toApp = new PipedOutputStream(app);
             PipedInputStream inContainer = new PipedInputStream(1 << 17);
             PipedOutputStream toContainer = new PipedOutputStream(inContainer)) {
            Thread container = Thread.ofVirtual().start(() -> play(new Container(toApp, inContainer)));
            Ended ended = new Conversation(app, toContainer).hold(functions, program, door, toStart, toRun);
            container.interrupt();
            return ended;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void play(Container container) {
        try {
            if (!isReady) {
                container.sleep();
                return;
            }
            Thread.sleep(start);
            container.send(Map.of("ready", true));
            container.hear();
            programs.remove().run(container);
            container.toApp.close();
        } catch (IOException | InterruptedException e) {
            // the app hung up
        }
    }
}
