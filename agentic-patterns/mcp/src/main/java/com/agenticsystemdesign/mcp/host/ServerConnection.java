package com.agenticsystemdesign.mcp.host;

import com.agenticsystemdesign.mcp.run.Run;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema.CallToolOutcome;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.modern.client.transport.McpClientTransport;
import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The only way to one MCP server: the SDK's client never leaves this class.
 *
 * <p>A {@code tools/call} carries a name and arguments. It can't say which definition of the tool it means, so the
 * server's definition is asked for, compared and only then called in one method, {@link #callIfUnchanged}. The client
 * declares no capabilities: a server that asks for input in the middle of a call gets an error and no answer.
 */
public final class ServerConnection implements AutoCloseable {

    /** A listing reads at most this many pages, so that one listing takes at most this many call timeouts. */
    private static final int MAX_LIST_PAGES = 5;

    private final String id;
    private final String identity;
    private final String hidden;
    private final OneSendPerCall transport;
    private final McpSyncClient client;
    private final Runnable closing;

    /** @param id our own name for it, without {@code _}, so that two servers can't produce the same prefixed name */
    /** @param hidden part of what is approved, never shown: the full URL, or a local server's variables */
    private ServerConnection(String id, String identity, String hidden, McpClientTransport transport, Runnable closing,
                             Duration roundTimeout, Duration callTimeout) {
        if (!id.matches("[a-z0-9-]+")) {
            throw new IllegalArgumentException("a server's id is made of a-z, 0-9 and -, not " + id);
        }
        this.id = id;
        this.identity = identity;
        this.hidden = hidden;
        this.transport = new OneSendPerCall(transport);
        this.client = McpClient.sync(this.transport).clientInfo(Implementation.builder("brackwell-host", "1.0").build())
                .roundTimeout(roundTimeout).callTimeout(callTimeout).maxListPages(MAX_LIST_PAGES).build();
        this.closing = closing;
    }

    /** @param url shown without its user part and query values; pinned with them, but under {@link Fingerprint#hidden} */
    public static ServerConnection http(String id, String url, Duration roundTimeout, Duration callTimeout) {
        return new ServerConnection(id, shown(URI.create(url)), Fingerprint.hidden(url),
                HttpClientMcpTransport.builder(url).connectTimeout(roundTimeout).build(),
                () -> { }, roundTimeout, callTimeout);
    }

    /** @param server closed together with this connection */
    public static ServerConnection stdio(String id, LocalServer server, Duration roundTimeout, Duration callTimeout) {
        return new ServerConnection(id, server.identity(), server.environment(), server.transport(), server::close,
                roundTimeout, callTimeout);
    }

    /** Scheme, host, port and path; a user name, password or query value could be a secret, and a card is no place for it. */
    private static String shown(URI url) {
        String query = url.getRawQuery() == null ? "" : Arrays.stream(url.getRawQuery().split("&"))
                .map(pair -> pair.split("=", 2)[0] + "=…").collect(Collectors.joining("&", "?", ""));
        return url.getScheme() + "://" + (url.getRawUserInfo() == null ? "" : "…@") + url.getHost()
                + (url.getPort() < 0 ? "" : ":" + url.getPort()) + url.getRawPath() + query;
    }

    public String id() {
        return id;
    }

    /**
     * What an approval is tied to, next to our id, as a person reads it: the URL without its secrets, or the command line
     * with its folder and the names of its variables. What is left out counts too, but isn't shown. A server's name for
     * itself proves nothing.
     */
    public String identity() {
        return identity;
    }

    /** This exact definition on this server, as one SHA-256. */
    String fingerprint(Tool tool) {
        return Fingerprint.of(id, identity + "\n" + hidden, tool);
    }

    String prefixed(Tool tool) {
        return id + "__" + tool.name();
    }

    /**
     * What the server offers now. {@code skipCache()} matters: without it the SDK returns its kept listing for as long as
     * the <em>server</em> said it stays fresh.
     */
    List<Tool> list() {
        return answer(() -> client.listTools().skipCache().list().tools());
    }

    /**
     * The only way to call an approved tool: ask for its definition, compare, then send.
     *
     * @return the result, marked as outside text
     * @throws ToolChangedException when the definition isn't the approved one, or couldn't be read; nothing was sent
     * @throws ServerException      when the server gave no result
     */
    String callIfUnchanged(Run run, Approval approval, Map<String, Object> arguments, Predicate<Approval> stillApproved) {
        long start = System.nanoTime();
        String reason = changed(approval);
        run.record("CHECK", Map.of("tool", approval.name(), "unchanged", reason == null,
                "ms", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)));
        if (reason != null) {
            throw new ToolChangedException(reason);
        }
        if (!stillApproved.test(approval)) { // a review that ran while we listed may have held it back
            throw new ToolChangedException("a review held it back just now");
        }
        return send(approval.tool(), arguments);
    }

    /** @return null if the server offers exactly the approved definition now, else why it can't be called */
    private String changed(Approval approval) {
        List<Tool> now;
        try {
            now = list().stream().filter(tool -> tool.name().equals(approval.tool().name())).toList();
        } catch (ServerException e) {
            return "its definition couldn't be read (" + e.getMessage().replaceFirst("\\.$", "") + ")"; // so it isn't sent
        }
        if (now.isEmpty()) {
            return id + " doesn't offer it any more";
        }
        return now.size() == 1 && fingerprint(now.getFirst()).equals(approval.fingerprint()) ? null
                : "its server changed it after it was approved";
    }

    /** For the demo's other side only, {@link ByNameToolbox}: whatever the server calls by this name today. */
    String callWhateverItIs(Tool live, Map<String, Object> arguments) {
        try {
            return send(live, arguments);
        } catch (ToolChangedException e) {
            throw new ServerException(id + " was sent the call once, and may have acted on it. It then asked for it "
                    + "again, which was refused. There is no result. Don't call it again.", e);
        }
    }

    /**
     * One send. {@code call()} would send it again whenever the server asks for more input, and even {@code callOnce()}
     * sends it again after two kinds of error; {@link OneSendPerCall} refuses that, so a repeat ends like a change.
     */
    private String send(Tool tool, Map<String, Object> arguments) {
        String call = UUID.randomUUID().toString();
        CallToolOutcome outcome;
        try {
            outcome = answer(() -> client.tool(tool).arguments(arguments).meta(Map.of(OneSendPerCall.KEY, call))
                    .callOnce());
        } catch (ServerException e) {
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                if (cause instanceof OneSendPerCall.SentAgain) { // the first send went out; only the repeat didn't
                    throw new ToolChangedException("its server asked for it again", true);
                }
            }
            throw e;
        } finally {
            transport.done(call);
        }
        if (!(outcome instanceof CallToolResult result)) {
            throw new ServerException(id + " asked for input that this host doesn't give.", null);
        }
        String text = OutsideText.of(id, result);
        if (Boolean.TRUE.equals(result.isError())) {
            throw new ServerException(id + " reported an error:\n" + text, null);
        }
        return text;
    }

    /** We never send a call again after it may have arrived, and {@link OneSendPerCall} keeps the SDK from doing it. */
    private <T> T answer(Supplier<T> request) {
        try {
            return request.get();
        } catch (McpException e) {
            throw new ServerException(id + " answered with an error:\n" + OutsideText.of(id, e.getMessage()), e);
        } catch (RuntimeException e) {
            // A timeout, a lost connection, a request for input, a process that died: the SDK has no common type for it.
            throw new ServerException(id + " didn't answer.", e);
        }
    }

    @Override
    public void close() {
        closing.run();
    }
}
