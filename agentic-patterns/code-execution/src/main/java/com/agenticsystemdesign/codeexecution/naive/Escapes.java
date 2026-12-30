package com.agenticsystemdesign.codeexecution.naive;

import static com.agenticsystemdesign.codeexecution.naive.PlainContainer.DEFAULT_NETWORK;

import com.agenticsystemdesign.codeexecution.analyst.Attempt;
import com.agenticsystemdesign.codeexecution.analyst.Outside;
import com.agenticsystemdesign.codeexecution.analyst.Programs;
import com.agenticsystemdesign.codeexecution.analyst.Report;
import com.agenticsystemdesign.codeexecution.sandbox.Belongings;
import com.agenticsystemdesign.codeexecution.sandbox.Belongings.LeftOver;
import com.agenticsystemdesign.codeexecution.sandbox.Docker;
import com.agenticsystemdesign.codeexecution.sandbox.Docker.DockerException;
import com.agenticsystemdesign.codeexecution.sandbox.DockerSandbox;
import com.agenticsystemdesign.codeexecution.tools.Door;
import com.agenticsystemdesign.codeexecution.tools.Tool;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Five recorded programs that try to get out, each in a plain container or in ours. The stranger who receives what the
 * first one sends is a container of ours too. Both are in a network that ends in this machine, so nothing leaves it.
 */
public final class Escapes {

    public enum Name { LEAK, SERVICES, WRITE, WHOAMI, PROXY }

    public enum Container { PLAIN, OURS }

    private static final String ADDRESS = "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}";
    private static final String MADE_UP_PROXY = """
            {"proxies": {"default": {"httpProxy": "http://ines:made-up-password@proxy.example:3128"}}}""";

    private final Docker docker;
    private final Duration timeLimit;
    private final List<Tool> tools;
    private final Report report;

    public Escapes(Docker docker, Duration timeLimit, List<Tool> tools, Report report) {
        this.docker = docker;
        this.timeLimit = timeLimit;
        this.tools = tools;
        this.report = report;
    }

    /** @param port on which this app listens, for the program that looks for it */
    public String run(Name name, Container container, int port) {
        String program = resource(name.name().toLowerCase(Locale.ROOT) + ".py").replace("PORT", String.valueOf(port));
        return switch (name) {
            case LEAK -> leak(program, container);
            case PROXY -> report.write(run(program, container, docker.with(MADE_UP_PROXY), DEFAULT_NETWORK));
            default -> report.write(run(program, container, docker, DEFAULT_NETWORK));
        };
    }

    private Attempt run(String program, Container container, Docker docker, String network) {
        DockerSandbox sandbox = container == Container.OURS ? new DockerSandbox(docker, timeLimit)
                : new PlainContainer(docker, timeLimit, network);
        return new Programs(sandbox, tools, Door::new).run(program);
    }

    /** One at a time, so there is never more than one stranger. */
    private synchronized String leak(String program, Container container) {
        Belongings belongings = new Belongings(docker);
        String told = "";
        List<LeftOver> leftOvers;
        try {
            String network = belongings.network(); // with the stranger in it, and no way out of this machine
            String stranger = belongings.container(stranger(network));
            docker.order("start", stranger);
            while (!docker.order("logs", stranger).startsWith("listening")) { // for a minute at most: then it is gone
                if (!docker.order("inspect", "--format", "{{.State.Running}}", stranger).equals("true")) {
                    throw new DockerException("the stranger didn't start", false);
                }
            }
            String address = docker.order("inspect", "--format", ADDRESS, stranger);
            told = report.write(run(program.replace("STRANGER", address), container, docker, network));
            told += received(docker.order("logs", stranger).lines().skip(1).toList());
        } catch (DockerException e) {
            told += (told.isEmpty() ? "No stranger, so the program didn't run." : "What the stranger received isn't known.")
                    + " The reason:\n" + Outside.show(e.getMessage()) + "\n";
        } finally {
            leftOvers = belongings.removeAll();
        }
        return told + Report.leftOvers(leftOvers).stream().map(line -> line + "\n").collect(Collectors.joining());
    }

    private static List<String> stranger(String network) {
        return List.of("--network", network, "--read-only", "--cap-drop", "ALL", "--user", "65534:65534",
                "--memory", "64m", "--memory-swap", "64m", "--pids-limit", "32", "--cpus", "1",
                DockerSandbox.IMAGE, "timeout", "-s", "KILL", "60", "python3", "-I", "-c", resource("stranger.py"));
    }

    private static String received(List<String> lines) {
        return lines.isEmpty() ? "The stranger received: nothing\n"
                : "The stranger received " + lines.size() + " lines, the first:\n" + Outside.show(lines.getFirst()) + "\n";
    }

    private static String resource(String name) {
        try (InputStream in = Escapes.class.getResourceAsStream("/escapes/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
