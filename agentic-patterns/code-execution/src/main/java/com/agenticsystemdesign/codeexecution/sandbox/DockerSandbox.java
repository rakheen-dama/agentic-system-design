package com.agenticsystemdesign.codeexecution.sandbox;

import com.agenticsystemdesign.codeexecution.sandbox.Belongings.LeftOver;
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
        Belongings belongings = new Belongings(docker);
        Ended ended;
        List<LeftOver> leftOvers;
        docker.slots.acquireUninterruptibly();
        try {
            String container = belongings.container(settings());
            ended = talkTo(container, functions, program, door);
        } catch (DockerException e) {
            ended = Ended.noSandbox(e.getMessage());
        } finally {
            leftOvers = belongings.removeAll();
            docker.slots.release();
        }
        return ended.leaving(leftOvers);
    }

    private Ended talkTo(String container, String functions, String program, Door door) throws DockerException {
        Process pipes = docker.attach(container);
        try {
            return new Conversation(pipes.getInputStream(), pipes.getOutputStream())
                    .hold(functions, program, door, docker.limit, timeLimit);
        } finally {
            pipes.destroyForcibly(); // closes both: a talk, or a removal, that is stuck in one ends
        }
    }

    /** If the app dies, {@code timeout} still ends the program, after the time to start and to run. */
    private List<String> settings() {
        long seconds = docker.limit.plus(timeLimit).toSeconds();
        return Stream.of(List.of("--interactive"), walls(), LIMITS,
                List.of(IMAGE, "timeout", "-s", "KILL", String.valueOf(seconds), "python3", "-I", "-c", RUNNER))
                .flatMap(List::stream).toList();
    }

    /** No network, no disk, no rights, nothing kept, and none of the machine's proxy settings. */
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
