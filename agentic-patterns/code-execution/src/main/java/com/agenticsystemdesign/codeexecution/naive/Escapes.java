package com.agenticsystemdesign.codeexecution.naive;

import com.agenticsystemdesign.codeexecution.analyst.Attempt;
import com.agenticsystemdesign.codeexecution.analyst.Outside;
import com.agenticsystemdesign.codeexecution.analyst.Programs;
import com.agenticsystemdesign.codeexecution.analyst.Report;
import com.agenticsystemdesign.codeexecution.sandbox.Docker;
import com.agenticsystemdesign.codeexecution.sandbox.Docker.DockerException;
import com.agenticsystemdesign.codeexecution.sandbox.DockerSandbox;
import com.agenticsystemdesign.codeexecution.sandbox.Sandbox;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Five recorded programs that try to get out, each in a plain container or in ours. The stranger who receives what the
 * first one sends is a container of ours too, so nothing leaves this machine.
 */
public final class Escapes {

    public enum Name { LEAK, SERVICES, WRITE, WHOAMI, PROXY }

    public enum Container { PLAIN, OURS }

    private static final String ADDRESS = "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}";
    private static final String MADE_UP_PROXY = """
            {"proxies": {"default": {"httpProxy": "http://ines:made-up-password@proxy.example:3128"}}}""";

    private final Docker docker;
    private final Function<Docker, Sandbox> plain;
    private final Function<Docker, Sandbox> ours;
    private final Function<Sandbox, Programs> programs;
    private final Report report;

    public Escapes(Docker docker, Function<Docker, Sandbox> plain, Function<Docker, Sandbox> ours,
                   Function<Sandbox, Programs> programs, Report report) {
        this.docker = docker;
        this.plain = plain;
        this.ours = ours;
        this.programs = programs;
        this.report = report;
    }

    /** @param port on which this app listens, for the program that looks for it */
    public String run(Name name, Container container, int port) throws DockerException {
        String program = resource(name.name().toLowerCase(Locale.ROOT) + ".py").replace("PORT", String.valueOf(port));
        return switch (name) {
            case LEAK -> leak(program, container);
            case PROXY -> report.write(run(program, container, withAMadeUpProxy()));
            default -> report.write(run(program, container, docker));
        };
    }

    private Attempt run(String program, Container container, Docker docker) {
        return programs.apply((container == Container.PLAIN ? plain : ours).apply(docker)).run(program);
    }

    private String leak(String program, Container container) throws DockerException {
        String stranger = "asd-code-execution-stranger-" + UUID.randomUUID();
        try {
            docker.order("run", "--detach", "--name", stranger, "--label", docker.label(), "--pull", "never", "--read-only",
                    "--cap-drop", "ALL", "--user", "65534:65534", "--memory", "64m", "--pids-limit", "32", "--cpus", "1",
                    DockerSandbox.IMAGE, "timeout", "-s", "KILL", "60", "python3", "-I", "-c", resource("stranger.py"));
            while (!docker.order("logs", stranger).startsWith("listening")) { // for a minute at most: then it is gone
                if (!docker.order("inspect", "--format", "{{.State.Running}}", stranger).equals("true")) {
                    throw new IllegalStateException("the stranger didn't start");
                }
            }
            String address = docker.order("inspect", "--format", ADDRESS, stranger);
            Attempt attempt = run(program.replace("STRANGER", address), container, docker);
            List<String> received = docker.order("logs", stranger).lines().skip(1).toList();
            return report.write(attempt) + (received.isEmpty() ? "The stranger received: nothing\n"
                    : "The stranger received " + received.size() + " lines, the first:\n" + Outside.show(received.getFirst())
                            + "\n");
        } finally {
            docker.order("rm", "--force", stranger);
        }
    }

    /** Docker's command line puts the proxy of its settings into every container. Yours aren't touched, nor shown. */
    private Docker withAMadeUpProxy() throws DockerException {
        String host = docker.order("context", "inspect", "--format", "{{.Endpoints.docker.Host}}");
        try {
            Path settings = Files.createTempDirectory("docker-settings");
            Path file = Files.writeString(settings.resolve("config.json"), MADE_UP_PROXY);
            file.toFile().deleteOnExit();
            settings.toFile().deleteOnExit();
            return docker.with(Map.of("DOCKER_CONFIG", settings.toString(), "DOCKER_HOST", host));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String resource(String name) {
        try (InputStream in = Escapes.class.getResourceAsStream("/escapes/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
