package com.agenticsystemdesign.mcp.host;

import io.modelcontextprotocol.modern.client.transport.StdioMcpClientTransport;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * An MCP server that runs on our machine, as a child process. The SDK could start it too, but its launcher
 * ({@code StdioMcpClientTransport.builder(ServerParameters)}) hands the child our whole environment, API keys included.
 * So the process is ours, and the SDK gets its two pipes.
 *
 * <p>This is no sandbox: the child runs as the same user, with the same files and the same network.
 */
public final class LocalServer implements AutoCloseable {

    private final String identity;
    private final String environment;
    private final Process process;
    private final StdioMcpClientTransport transport;
    private final Duration patience;

    private LocalServer(String identity, String environment, Process process, Duration patience) {
        this.identity = identity;
        this.environment = environment;
        this.process = process;
        this.transport = StdioMcpClientTransport.builder(process.getInputStream(), process.getOutputStream()).start();
        this.patience = patience;
    }

    /**
     * @param command     the program and its arguments, as a list: no shell reads them
     * @param environment every variable the child gets from us
     * @param log         where its stderr goes; stdout belongs to the protocol
     * @param patience    how long {@link #close()} lets it finish by itself
     */
    public static LocalServer start(List<String> command, Map<String, String> environment, Path directory, Path log,
                                    Duration patience) {
        Path stderr = log.toAbsolutePath();
        ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile())
                .redirectError(stderr.toFile());
        builder.environment().clear(); // it starts as a copy of ours
        builder.environment().putAll(environment);
        try {
            Files.createDirectories(stderr.getParent());
            return new LocalServer(identity(command, environment, directory), keyed(environment), builder.start(),
                    patience);
        } catch (IOException e) {
            throw new UncheckedIOException("can't start " + command, e);
        }
    }

    /**
     * Everything that decides what runs, as a shell would read it: the folder, the names of its variables and the full
     * command line, quoted so that two different commands never read the same. The values are left out: anyone who can
     * reach the host can read this on a card, and a short value such as an account name could be guessed from its hash.
     */
    private static String identity(List<String> command, Map<String, String> environment, Path directory) {
        return Stream.of(Stream.of("cd", directory.toAbsolutePath().toString(), "&&", "env", "-i"),
                        new TreeMap<>(environment).entrySet().stream()
                                .map(variable -> variable.getKey() + "=…"),
                        command.stream()).flatMap(words -> words)
                .map(word -> word.matches("[\\w./:=@%+,&…-]+") ? word : "'" + word.replace("'", "'\\''") + "'")
                .collect(Collectors.joining(" "));
    }

    /**
     * The values, for the fingerprint only: an HMAC under a key that this server object makes and keeps, so that no card
     * and no fingerprint gives a value away. A restart makes a new key, and approvals don't survive a restart anyway.
     */
    private static String keyed(Map<String, String> environment) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            byte[] key = new byte[32];
            new SecureRandom().nextBytes(key);
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            new TreeMap<>(environment).forEach((name, value) ->
                    mac.update((name + "=" + value + "\0").getBytes(StandardCharsets.UTF_8)));
            return HexFormat.of().formatHex(mac.doFinal());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("every Java has HmacSHA256", e);
        }
    }

    String identity() {
        return identity;
    }

    /** Never shown. */
    String environment() {
        return environment;
    }

    StdioMcpClientTransport transport() {
        return transport;
    }

    boolean isRunning() {
        return process.isAlive();
    }

    /** Ends the server's input, which tells it to stop, and kills it if it doesn't. Returns when it is gone. */
    @Override
    public void close() {
        // On a thread of its own: it waits for a write to finish, and a hung child whose pipe is full never reads it.
        Thread.startVirtualThread(transport::close);
        try {
            if (process.waitFor(patience.toMillis(), TimeUnit.MILLISECONDS)) {
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // in a hurry: no more patience
        }
        process.destroyForcibly().onExit().join();
    }
}
