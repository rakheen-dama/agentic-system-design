package com.agenticsystemdesign.codeexecution.sandbox;

import com.agenticsystemdesign.codeexecution.sandbox.Docker.DockerException;
import com.agenticsystemdesign.codeexecution.tools.Door;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * A new container for each program, removed however the program ends. It shares the machine's kernel: a hole in that
 * is a way out, so in production each program gets a small virtual machine instead.
 */
public class DockerSandbox implements Sandbox {

    /** Python 3.14 on Debian, by its digest: the tag alone can stand for something else tomorrow. */
    public static final String IMAGE = "python:3.14.11-slim-trixie"
            + "@sha256:6d1ef73b35eb9aa9e2e268517bc82e2e8ec7a74dbac397b46c70b020331084d0";

    /** Every container has these, so that no program can harm the machine that it runs on. */
    private static final List<String> LIMITS = List.of("--pids-limit", "32",
            "--memory", "256m", "--memory-swap", "256m", "--cpus", "1");

    private static final String RUNNER = runner();

    private final Docker docker;
    private final Duration timeLimit;

    public DockerSandbox(Docker docker, Duration timeLimit) {
        this.docker = docker;
        this.timeLimit = timeLimit;
    }

    @Override
    public Ended run(String functions, String program, Door door) {
        String name = "asd-code-execution-" + UUID.randomUUID();
        docker.slots.acquireUninterruptibly();
        try {
            docker.order(create(name)); // answered before start is sent: no removal can overtake a creation
            return talkTo(name, functions, program, door);
        } catch (DockerException e) {
            return Ended.noSandbox(e.getMessage()).leaving(e.noAnswer ? name : null);
        } finally {
            docker.slots.release();
        }
    }

    private Ended talkTo(String name, String functions, String program, Door door) {
        Process pipes = null;
        String leftOver;
        Ended ended;
        try {
            pipes = docker.attach(name);
            ended = new Conversation(pipes.getInputStream(), pipes.getOutputStream())
                    .hold(functions, program, door, docker.limit, timeLimit);
        } catch (IOException e) {
            ended = Ended.noSandbox("docker start couldn't be sent");
        } finally {
            if (pipes != null) {
                pipes.destroyForcibly(); // closes both: a talk, or a removal, that is stuck in one ends
            }
            leftOver = remove(name) ? null : name;
        }
        return ended.leaving(leftOver);
    }

    /** The only one who removes this container. */
    private boolean remove(String name) {
        boolean interrupted = Thread.interrupted(); // also when nobody wants the answer any more
        try {
            docker.order("rm", "--force", name);
            return true;
        } catch (DockerException e) {
            return false;
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** If the app dies, {@code timeout} still ends the program, after the time to start and to run. */
    private String[] create(String name) {
        long seconds = docker.limit.plus(timeLimit).toSeconds();
        return Stream.of(
                List.of("create", "--interactive", "--name", name, "--label", docker.label(),
                        "--pull", "never"),
                walls(), LIMITS,
                List.of(IMAGE, "timeout", "-s", "KILL", String.valueOf(seconds),
                        "python3", "-I", "-c", RUNNER))
                .flatMap(List::stream).toArray(String[]::new);
    }

    /** No network, nowhere to write, no rights, nothing kept, and none of the machine's proxy settings. */
    protected List<String> walls() {
        List<String> walls = new ArrayList<>(List.of(
                "--network", "none",
                "--read-only", "--ipc", "none",
                "--cap-drop", "ALL", "--security-opt", "no-new-privileges", "--user", "65534:65534",
                "--log-driver", "none"));
        for (String proxy : List.of("HTTP_PROXY", "HTTPS_PROXY", "FTP_PROXY", "ALL_PROXY", "NO_PROXY")) {
            walls.addAll(List.of("--env", proxy + "=", "--env", proxy.toLowerCase(Locale.ROOT) + "="));
        }
        return walls;
    }

    private static String runner() {
        try (InputStream in = DockerSandbox.class.getResourceAsStream("/runner.py")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
