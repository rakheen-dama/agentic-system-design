package com.agenticsystemdesign.incidentinvestigationagent.support;

import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.github.dockerjava.api.model.Volume;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * Temporal's dev server in a container, started as compose.yaml starts it: {@code temporalio/temporal:1.10.2},
 * {@code server start-dev --ip 0.0.0.0 --db-filename /home/temporal/temporal.db}, with its database on a named
 * volume. For the tests that need a real server: the in-memory test server never moves a dead worker's sticky
 * tasks to a new worker, and it can't be restarted at all.
 *
 * <p>Its gRPC port is pinned to one host port for every container it starts, so after {@link #restart()} the app's
 * client ({@code agent.temporal.target}) reconnects by itself, as it would to a restarted compose service.
 */
public final class TemporalDevServer implements AutoCloseable {

    private static final DockerImageName IMAGE = DockerImageName.parse("temporalio/temporal:1.10.2");
    private static final int GRPC = 7233;
    /** The image runs as uid 1000 and has no /data: the volume goes on its home (agents-and-harnesses, WP0). */
    private static final String HOME = "/home/temporal";

    private int port = freePort();
    private final String volume = "asd-iia-test-temporal-" + UUID.randomUUID().toString().substring(0, 8);
    private GenericContainer<?> container;

    public synchronized void start() {
        if (container == null) {
            DockerClientFactory.instance().client().createVolumeCmd().withName(volume)
                    .withLabels(sessionLabels()) // Ryuk removes it with the session's containers if close() never runs
                    .exec();
            container = newContainer();
            for (int attempt = 1; ; attempt++) {
                try {
                    container.start();
                    return;
                } catch (RuntimeException e) {
                    // The port was free when we looked, then another process took it: look again, start again.
                    if (attempt == 3 || !portTaken(e)) {
                        throw e;
                    }
                    port = freePort();
                    container = newContainer();
                }
            }
        }
    }

    private static boolean portTaken(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String message = t.getMessage();
            if (message != null && (message.contains("address already in use") // the OS
                    || message.contains("port is already allocated"))) {         // Docker's port binding
                return true;
            }
        }
        return false;
    }

    /** host:port of the gRPC frontend: what {@code agent.temporal.target} points at. */
    public String target() {
        return "127.0.0.1:" + port;
    }

    /**
     * Kills and removes the container, then starts a new one on the same volume and port: all that carries over is
     * the database file. A harder stop than {@code docker compose down}: the server gets no chance to shut down
     * cleanly.
     */
    public synchronized void restart() {
        container.stop();
        container = newContainer();
        container.start();
    }

    @Override
    public synchronized void close() {
        if (container != null) {
            container.stop();
            container = null;
            DockerClientFactory.instance().client().removeVolumeCmd(volume).exec();
        }
    }

    private GenericContainer<?> newContainer() {
        return new GenericContainer<>(IMAGE)
                .withCommand("server", "start-dev", "--ip", "0.0.0.0", "--db-filename", HOME + "/temporal.db")
                .withCreateContainerCmdModifier(cmd -> cmd
                        .withExposedPorts(ExposedPort.tcp(GRPC))
                        .getHostConfig()
                        .withPortBindings(new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1", port),
                                ExposedPort.tcp(GRPC)))
                        .withBinds(new Bind(volume, new Volume(HOME))))
                // The CLI prints its addresses once the server is up; the workers then wait for the namespace.
                .waitingFor(Wait.forLogMessage(".*Temporal Server:.*", 1).withStartupTimeout(Duration.ofMinutes(1)));
    }

    private static Map<String, String> sessionLabels() {
        var labels = new HashMap<>(DockerClientFactory.DEFAULT_LABELS);
        labels.put(DockerClientFactory.TESTCONTAINERS_SESSION_ID_LABEL, DockerClientFactory.SESSION_ID);
        return labels;
    }

    private static int freePort() {
        // Probe the address Docker binds (127.0.0.1), not the wildcard: on macOS a wildcard probe succeeds on a port
        // another process already holds on 127.0.0.1, and Docker's bind then fails.
        try (var socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
