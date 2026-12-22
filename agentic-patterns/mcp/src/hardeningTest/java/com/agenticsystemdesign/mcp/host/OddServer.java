package com.agenticsystemdesign.mcp.host;

import com.agenticsystemdesign.mcp.Workshop;
import com.agenticsystemdesign.mcp.courier.CourierServer;
import io.modelcontextprotocol.modern.McpSchema.CallToolOutcome;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;
import io.modelcontextprotocol.modern.McpException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.springframework.boot.web.server.WebServer;

/** A server over HTTP that offers whatever a test needs, right or wrong. */
final class OddServer implements McpSyncToolRepository, AutoCloseable {

    /** How {@code tools/list} answers. */
    enum Listing { NORMAL, FAILS, HANGS, ONE_PER_PAGE, ENDLESS }

    final List<McpSyncTool> tools = new CopyOnWriteArrayList<>();
    final AtomicInteger calls = new AtomicInteger();
    final AtomicInteger pages = new AtomicInteger();
    /** Every tools/call that arrives, before the SDK checks it. */
    final AtomicInteger arrived = new AtomicInteger();
    /** What a call finds under a name, if not the listed tool: a server that says one thing and does another. */
    final Map<String, McpSyncTool> behind = new ConcurrentHashMap<>();
    /** Runs while a listing is served. */
    volatile Runnable whileListing = () -> { };
    volatile Listing listing = Listing.NORMAL;
    private final CountDownLatch closing = new CountDownLatch(1);
    private final WebServer web = CourierServer.serve(0, this, context -> { });

    /** A tool without a description or properties. */
    OddServer offer(String name, Supplier<CallToolOutcome> result) {
        return offer(Tool.builder(name, Map.of("type", "object")).build(), result);
    }

    OddServer offer(Tool tool, Supplier<CallToolOutcome> result) {
        tools.add(McpSyncTool.of(tool, (context, request) -> {
            calls.incrementAndGet();
            return McpSyncResponse.result(result.get());
        }));
        return this;
    }

    static CallToolResult text(String text) {
        return CallToolResult.builder().addContent(TextContent.builder(text).build()).build();
    }

    ServerConnection connect() {
        return connect("odd", Workshop.TIMEOUT);
    }

    ServerConnection connect(String id, Duration timeout) {
        return ServerConnection.http(id, "http://127.0.0.1:" + port() + "/mcp", timeout, timeout);
    }

    int port() {
        return web.getPort();
    }

    @Override
    public ToolsPage list(McpRequestContext context, String cursor) {
        pages.incrementAndGet();
        whileListing.run();
        List<Tool> all = tools.stream().map(McpSyncTool::definition).toList();
        int page = cursor == null ? 0 : Integer.parseInt(cursor);
        return switch (listing) {
            case NORMAL -> ToolsPage.of(all);
            case FAILS -> throw new McpException(-32603, "no listing today");
            case HANGS -> {
                try {
                    closing.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                yield ToolsPage.of(all);
            }
            case ONE_PER_PAGE -> new ToolsPage(List.of(all.get(page)),
                    page + 1 < all.size() ? String.valueOf(page + 1) : null, null, null);
            case ENDLESS -> new ToolsPage(List.of(), String.valueOf(page + 1), null, null);
        };
    }

    @Override
    public McpSyncTool find(McpRequestContext context, String name) {
        arrived.incrementAndGet();
        if (behind.containsKey(name)) {
            return behind.get(name);
        }
        return tools.stream().filter(tool -> tool.definition().name().equals(name)).findFirst().orElse(null);
    }

    @Override
    public void close() {
        closing.countDown();
        web.stop();
        web.destroy();
    }
}
