package com.agenticsystemdesign.codeexecution.sandbox;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** Docker's command line: one order at a time, each with a time limit, and its answer is read. */
public final class Docker {

    private static final String LABEL = "asd.code-execution";

    /** Docker said no, or nothing. */
    public static final class DockerException extends Exception {

        /** Nobody knows whether the order was carried out. */
        final boolean noAnswer;

        public DockerException(String message, boolean noAnswer) {
            super(message);
            this.noAnswer = noAnswer;
        }
    }

    /**
     * At most two programs run at once, also when whoever asked has hung up; the others wait. None runs before the
     * containers of an earlier start are gone.
     */
    final Semaphore slots;
    final Duration limit;
    private final String command;
    private final String settings;
    private Map<String, String> environment;
    private volatile String owner;

    public Docker(String command, Duration limit) {
        this(command, limit, "{}", new Semaphore(0), null);
    }

    private Docker(String command, Duration limit, String settings, Semaphore slots, String owner) {
        this.command = command;
        this.limit = limit;
        this.settings = settings;
        this.slots = slots;
        this.owner = owner;
    }

    /** The same Docker, whose command line has these settings, as its {@code config.json} would hold them. */
    public Docker with(String settings) {
        return new Docker(command, limit, settings, slots, owner);
    }

    /**
     * Removes what an earlier start left behind, and lets programs run from now on.
     *
     * @param owner whose containers these are: the app's port
     */
    public void open(String owner) throws DockerException {
        this.owner = owner;
        try {
            sweep("ps --all", "rm --force"); // first, since a network with a container in it can't be removed
            sweep("network ls", "network rm");
        } finally {
            slots.release(2);
        }
    }

    private void sweep(String list, String remove) throws DockerException {
        List<String> old = order((list + " --quiet --filter label=" + label()).split(" ")).lines().toList();
        if (!old.isEmpty()) {
            order(Stream.concat(Stream.of(remove.split(" ")), old.stream()).toArray(String[]::new));
        }
    }

    public String label() {
        return LABEL + "=" + owner;
    }

    public String order(String... words) throws DockerException {
        return send(environment(), words);
    }

    /** A container's stdin and stdout, as this process's. What it writes to stderr goes nowhere. */
    Process attach(String container) throws DockerException {
        ProcessBuilder start = process(environment(), "start", "--attach", "--interactive", container);
        try {
            return start.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException e) {
            throw noCommand();
        }
    }

    /**
     * The command line copies the proxies of your {@code ~/.docker/config.json}, passwords included, into every
     * container. So yours only says where your Docker is, once, and every order is sent with settings of ours.
     */
    private synchronized Map<String, String> environment() throws DockerException {
        if (environment == null) {
            try {
                String host = send(Map.of(), "context", "inspect", "--format", "{{.Endpoints.docker.Host}}");
                Path folder = Files.createTempDirectory("docker-settings");
                folder.toFile().deleteOnExit(); // before its file: it is deleted after it
                Files.writeString(folder.resolve("config.json"), settings).toFile().deleteOnExit();
                environment = Map.of("DOCKER_CONFIG", folder.toString(), "DOCKER_HOST", host);
            } catch (DockerException e) {
                throw new DockerException(e.getMessage(), false); // the order itself was never sent
            } catch (IOException e) {
                throw new DockerException("there is no place for Docker's settings: " + e.getClass().getSimpleName(), false);
            }
        }
        return environment;
    }

    private String send(Map<String, String> environment, String... words) throws DockerException {
        String what = Path.of(command).getFileName() + " " + words[0]; // not where on this machine it is
        try {
            Process docker = process(environment, words).start();
            try {
                if (!docker.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS)) {
                    throw new DockerException(what + " didn't answer within " + limit.toSeconds() + " seconds", true);
                }
                String answer = text(docker.getInputStream());
                String complaint = text(docker.getErrorStream()); // a warning isn't part of the answer
                if (docker.exitValue() != 0) {
                    throw new DockerException(what + ": " + complaint.lines().findFirst().orElse("no reason given"), false);
                }
                return answer;
            } finally {
                docker.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DockerException(what + " was interrupted", true);
        } catch (IOException e) {
            throw noCommand();
        }
    }

    private static String text(InputStream in) throws IOException {
        return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
    }

    private DockerException noCommand() {
        return new DockerException("there is no command \"" + command + "\" here", false);
    }

    private ProcessBuilder process(Map<String, String> environment, String... words) {
        ProcessBuilder builder = new ProcessBuilder(Stream.concat(Stream.of(command), Stream.of(words)).toList());
        builder.environment().putAll(environment);
        return builder;
    }
}
