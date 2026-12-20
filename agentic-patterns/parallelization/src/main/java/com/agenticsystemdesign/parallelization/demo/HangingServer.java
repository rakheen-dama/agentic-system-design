package com.agenticsystemdesign.parallelization.demo;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * A model server that accepts every call and never answers. It sees what the caller can't: whether a call that timed
 * out really hung up. A cancelled {@code Future} says "cancelled" either way; only the far end of the socket knows.
 */
public class HangingServer implements AutoCloseable {

    public enum State { OPEN, HUNG_UP }

    /** @param hungUpAfterMs counted from when the call arrived; null while the connection is open */
    public record Hang(String runId, String branch, State state, Long hungUpAfterMs) { }

    private static final class Connection {
        private final Socket socket;
        private final long opened = System.nanoTime();
        private volatile String[] path; // ["", run id, branch, "api", "chat"]; null until the request line is read
        private volatile Long hungUpAfterMs;

        private Connection(Socket socket) {
            this.socket = socket;
        }
    }

    /** Named once for both ends: the machine's own "loopback address" may be ::1 instead. */
    private static final String HOST = "127.0.0.1";

    private final ServerSocket listener;
    private final List<Connection> connections = new CopyOnWriteArrayList<>();

    /** Listens on a free port, on loopback only. */
    public HangingServer() {
        try {
            listener = new ServerSocket(0, 50, InetAddress.getByName(HOST));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Thread.ofVirtual().name("hanging-server").start(this::accept);
    }

    /** The base URL for one branch's calls. The run and the branch are in it, so the server knows who called. */
    public String baseUrl(String runId, String branch) {
        return "http://" + HOST + ":" + listener.getLocalPort() + "/" + runId + "/" + branch;
    }

    public List<Hang> hangs() {
        return connections.stream().filter(c -> c.path != null).map(c -> {
            Long hungUpAfterMs = c.hungUpAfterMs; // read once: the client may hang up at this very moment
            return new Hang(c.path[1], c.path[2], hungUpAfterMs == null ? State.OPEN : State.HUNG_UP, hungUpAfterMs);
        }).toList();
    }

    /** Ends every call still waiting here, and forgets all of them. */
    public void release() {
        for (Connection connection : connections) {
            connections.remove(connection);
            close(connection.socket);
        }
    }

    private void accept() {
        while (!listener.isClosed()) {
            try {
                Connection connection = new Connection(listener.accept());
                connections.add(connection);
                Thread.ofVirtual().start(() -> waitForHangUp(connection));
            } catch (IOException e) {
                // closed, or a caller that left before it was accepted: the loop's condition tells which
            }
        }
    }

    private static void waitForHangUp(Connection connection) {
        try (Socket socket = connection.socket) {
            InputStream in = socket.getInputStream();
            StringBuilder requestLine = new StringBuilder();
            int b;
            while ((b = in.read()) != -1) { // end of stream, or an exception: the client has gone
                if (connection.path == null) {
                    if (b == '\n') { // POST /run-1/fees/api/chat HTTP/1.1
                        connection.path = requestLine.toString().split(" ")[1].split("/");
                    } else {
                        requestLine.append((char) b);
                    }
                }
            }
        } catch (IOException e) {
            // reset by the client: also gone
        }
        connection.hungUpAfterMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - connection.opened);
    }

    private static void close(AutoCloseable socket) {
        try {
            socket.close();
        } catch (Exception e) {
            // it is gone either way
        }
    }

    @Override
    public void close() {
        close(listener);
        release();
    }
}
