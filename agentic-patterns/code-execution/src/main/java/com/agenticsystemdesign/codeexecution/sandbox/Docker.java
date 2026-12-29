package com.agenticsystemdesign.codeexecution.sandbox;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** Docker's command line: one order at a time, each with a time limit, and its answer is read. */
public final class Docker {

    public static final String LABEL = "asd.code-execution";

    /** Docker said no, or nothing. */
    public static final class DockerException extends Exception {

        /** Nobody knows whether the order was carried out. */
        final boolean noAnswer;

        DockerException(String message, boolean noAnswer) {
            super(message);
            this.noAnswer = noAnswer;
        }
    }

    /** At most two programs run at once. None does before the containers of an earlier start are gone. */
    final Semaphore slots;
    final Duration limit;
    private final String command;
    private final Map<String, String> environment;
    private volatile String owner;

    public Docker(String command, Duration limit) {
        this(command, limit, Map.of(), new Semaphore(0), null);
    }

    private Docker(String command, Duration limit, Map<String, String> environment, Semaphore slots, String owner) {
        this.command = command;
        this.limit = limit;
        this.environment = environment;
        this.slots = slots;
        this.owner = owner;
    }

    /** The same Docker, whose command line sees other settings. */
    public Docker with(Map<String, String> environment) {
        return new Docker(command, limit, environment, slots, owner);
    }

    /**
     * Removes what an earlier start left behind, and lets programs run from now on.
     *
     * @param owner whose containers these are: the app's port, which only one app can hold
     */
    public void open(String owner) throws DockerException {
        this.owner = owner;
        try {
            List<String> old = order("ps", "--all", "--quiet", "--filter", "label=" + label()).lines().toList();
            if (!old.isEmpty()) {
                order(Stream.concat(Stream.of("rm", "--force"), old.stream()).toArray(String[]::new));
            }
        } finally {
            slots.release(2);
        }
    }

    public String label() {
        return LABEL + "=" + owner;
    }

    public String order(String... words) throws DockerException {
        String what = command + " " + words[0];
        try {
            Process docker = start(words).redirectErrorStream(true).start();
            try {
                if (!docker.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS)) {
                    throw new DockerException(what + " didn't answer within " + limit.toSeconds() + " seconds", true);
                }
                String answer = new String(docker.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
                if (docker.exitValue() != 0) {
                    throw new DockerException(what + ": " + answer.lines().findFirst().orElse("no reason given"), false);
                }
                return answer;
            } finally {
                docker.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DockerException(what + " was interrupted", true);
        } catch (IOException e) {
            throw new DockerException("there is no command \"" + command + "\" here", false);
        }
    }

    /** The container's stdin and stdout, as this process's. What it writes to stderr goes nowhere. */
    Process attach(String container) throws IOException {
        return start("start", "--attach", "--interactive", container).redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
    }

    private ProcessBuilder start(String... words) {
        ProcessBuilder builder = new ProcessBuilder(Stream.concat(Stream.of(command), Stream.of(words)).toList());
        builder.environment().putAll(environment);
        return builder;
    }
}
