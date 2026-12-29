package com.agenticsystemdesign.codeexecution.sandbox;

import com.agenticsystemdesign.codeexecution.sandbox.Sandbox.Ended;
import com.agenticsystemdesign.codeexecution.tools.Door;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One program's requests and their answers, a line of JSON each, over the container's two pipes. The program can
 * write to them itself, so nothing that arrives is believed: it is a call, an end, or the end of the run.
 */
final class Conversation {

    static final int MOST_CALLS = 500;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode READY = JSON.readTree("{\"ready\": true}");

    private final Lines from;
    private final OutputStream to;

    Conversation(InputStream from, OutputStream to) {
        this.from = new Lines(from);
        this.to = to;
    }

    /**
     * Talks on a thread of its own, and waits no longer than it may. A talk that is still stuck in a pipe after that
     * ends when the caller closes the pipes.
     *
     * @param toRun counted from the moment when Python is ready
     */
    Ended hold(String functions, String program, Door door, Duration toStart, Duration toRun) {
        CompletableFuture<Boolean> ready = new CompletableFuture<>();
        FutureTask<Ended> talk = new FutureTask<>(() -> talk(functions, program, door, ready));
        Thread.ofVirtual().name("conversation").start(talk);
        if (within(toStart, ready) == null && ready.complete(false)) { // now it can't get ready any more
            return Ended.noSandbox(late("Python wasn't ready within " + toStart.toSeconds() + " seconds"));
        }
        Ended ended = within(toRun, talk);
        return ended != null ? ended : Ended.stopped(late("it ran longer than " + toRun.toSeconds() + " seconds"));
    }

    private static String late(String reason) {
        return Thread.currentThread().isInterrupted() ? "the app stopped waiting for it" : reason;
    }

    /** @return null if it took longer, or if nobody waits any more */
    private static <T> T within(Duration limit, Future<T> future) {
        try {
            return future.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException e) {
            throw new IllegalStateException("a tool failed", e.getCause());
        }
    }

    private Ended talk(String functions, String program, Door door, CompletableFuture<Boolean> ready) {
        try {
            if (!READY.equals(next()) || !ready.complete(true)) {
                return Ended.noSandbox("Python didn't start in the container");
            }
            say(Map.of("functions", functions, "program", program));
            for (int calls = 0; ; calls++) {
                JsonNode message = next();
                if (message == null) {
                    return Ended.stopped("it used too much memory, or ended itself");
                } else if (isEnd(message)) {
                    return end(message);
                } else if (!isCall(message)) {
                    return Ended.stopped("it wrote into the pipe that its tools use");
                } else if (calls == MOST_CALLS) {
                    return Ended.stopped("it made more than " + MOST_CALLS + " calls");
                }
                Door.Reply reply = door.call(message.get("call").asString(), message.get("arguments"));
                say(reply.refused() == null ? Map.of("result", reply.result())
                        : Map.of("refused", reply.refused()));
            }
        } catch (Lines.TooLong e) {
            return Ended.stopped("it printed too much, or sent too much in one call");
        } catch (JacksonException | CharacterCodingException e) {
            return Ended.stopped("it wrote into the pipe that its tools use");
        } catch (IOException e) { // the other end is gone
            return Ended.stopped("it used too much memory, or ended itself");
        } finally {
            ready.complete(false); // if it wasn't ready before it ended, it never will be
        }
    }

    private JsonNode next() throws IOException {
        String line = from.next();
        return line == null ? null : JSON.readTree(line);
    }

    private void say(Map<String, ?> message) throws IOException {
        to.write((JSON.writeValueAsString(message) + "\n").getBytes(StandardCharsets.UTF_8));
        to.flush();
    }

    private static boolean isCall(JsonNode message) {
        return message.isObject() && message.size() == 2 && message.path("call").isString()
                && message.has("arguments");
    }

    /** All three fields, each of the right type. */
    private static boolean isEnd(JsonNode message) {
        JsonNode error = message.path("error");
        JsonNode line = message.path("line");
        return message.isObject() && message.size() == 3 && message.path("printed").isString()
                && (error.isNull() || error.isString())
                && (line.isNull() || line.isIntegralNumber() && line.canConvertToInt());
    }

    private static Ended end(JsonNode message) {
        return message.get("error").isNull() ? Ended.finished(message.get("printed").asString())
                : Ended.failed(message.get("error").asString(),
                        message.get("line").isNull() ? null : message.get("line").asInt());
    }
}
