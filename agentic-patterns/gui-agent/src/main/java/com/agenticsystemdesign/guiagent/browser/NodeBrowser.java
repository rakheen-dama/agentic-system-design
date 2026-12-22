package com.agenticsystemdesign.guiagent.browser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The driver ({@code ts/src/driver.ts}) as a child process: one browser, one context, one page, for one run. It speaks
 * one JSON line per command over stdin and stdout, so no port exists that another program could use, and when the run
 * ends or this JVM dies, its input closes and it goes away with its browser.
 *
 * <p>One command at a time, each with a time limit. A late, broken or missing answer kills the process. Outside a press
 * that is a {@link BrowserException}; during a press it is {@link Verdict#UNKNOWN}, because the press may have landed.
 */
public class NodeBrowser implements Browser {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String EXITED = "\0exited";

    private final Process process;
    private final OutputStream input;
    private final BlockingQueue<String> answers = new LinkedBlockingQueue<>();
    private final Duration answerTimeout;
    private final Path screenshots;
    private final String name;
    private int looks;

    /**
     * @param command     how to start the driver, e.g. {@code node driver.ts http://127.0.0.1:8116}
     * @param screenshots a folder for a picture of every look, or null
     * @param name        what the pictures are called after
     */
    public NodeBrowser(List<String> command, Duration answerTimeout, Path screenshots, String name) {
        this.answerTimeout = answerTimeout;
        this.screenshots = screenshots;
        this.name = name;
        try {
            process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        } catch (IOException e) {
            throw new BrowserException("the driver can't be started: " + e.getMessage(), e);
        }
        input = process.getOutputStream();
        Thread.ofVirtual().name("driver-" + name).start(this::readAnswers);
    }

    @Override
    public int open(String url) {
        return ask(Map.of("cmd", "open", "url", url)).path("status").asInt(0);
    }

    @Override
    public synchronized Look look() {
        Map<String, Object> command = new LinkedHashMap<>(Map.of("cmd", "look"));
        String picture = screenshots == null ? null : screenshots.resolve(name + "-" + ++looks + ".png").toString();
        if (picture != null) {
            command.put("screenshot", picture);
        }
        try {
            return JSON.treeToValue(ask(command), Look.class).withScreenshot(picture);
        } catch (JacksonException | NullPointerException e) {
            kill();
            throw new BrowserException("the driver's look can't be read: " + e.getMessage(), e);
        }
    }

    @Override
    public Pressed press(int number, boolean guarded) {
        try {
            JsonNode answer = ask(Map.of("cmd", "press", "number", number, "guarded", guarded));
            return new Pressed(Verdict.valueOf(answer.path("verdict").asString()), answer.path("detail").asString(""));
        } catch (BrowserException | IllegalArgumentException e) { // silence, death or nonsense: it may have landed
            kill();
            return new Pressed(Verdict.UNKNOWN, "no usable answer from the driver: " + e.getMessage());
        }
    }

    private synchronized JsonNode ask(Map<String, Object> command) {
        String line;
        try {
            input.write((JSON.writeValueAsString(command) + "\n").getBytes(StandardCharsets.UTF_8));
            input.flush();
            line = answers.poll(answerTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (IOException e) {
            kill();
            throw new BrowserException("the driver has gone: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            kill();
            throw new BrowserException("interrupted while the driver worked", e);
        }
        if (line == null || line.equals(EXITED)) {
            kill();
            throw new BrowserException(line == null ? "no answer within " + answerTimeout : "the driver exited");
        }
        JsonNode answer;
        try {
            answer = JSON.readTree(line);
        } catch (JacksonException e) {
            kill();
            throw new BrowserException("the driver's answer isn't JSON: " + abbreviate(line), e);
        }
        if (!answer.isObject()) {
            kill();
            throw new BrowserException("the driver's answer isn't an object: " + abbreviate(line));
        }
        if (answer.has("error")) { // the command failed; the driver is still fine
            throw new BrowserException("the browser couldn't do it: " + answer.path("error").asString());
        }
        return answer;
    }

    private void readAnswers() {
        try (BufferedReader out = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line = out.readLine(); line != null; line = out.readLine()) {
                answers.add(line);
            }
        } catch (IOException e) {
            // the process went away; the waiting command learns it below
        }
        answers.add(EXITED);
    }

    /** The browser and its helpers first: a killed Node can't close them any more. */
    private void kill() {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly().onExit().completeOnTimeout(process, 2, TimeUnit.SECONDS).join();
    }

    /** Closes the driver's input, so it closes the browser and exits; if it doesn't within the limit, it is killed. */
    @Override
    public void close() {
        try {
            input.close();
            if (!process.waitFor(answerTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                kill();
            }
        } catch (IOException e) {
            kill();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            kill();
        }
    }

    boolean alive() {
        return process.isAlive();
    }

    private static String abbreviate(String line) {
        return line.length() <= 200 ? line : line.substring(0, 200) + "...";
    }
}
