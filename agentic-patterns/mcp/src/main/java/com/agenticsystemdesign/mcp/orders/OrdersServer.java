package com.agenticsystemdesign.mcp.orders;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;
import io.modelcontextprotocol.modern.server.transport.StdioMcpTransport;
import java.io.File;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.databind.json.JsonMapper;

/**
 * The workshop's own MCP server: one read-only tool over the order book, a JSON file. It runs as a child process of the
 * host and talks MCP over its standard input and output, so it has no port that anybody else could reach.
 */
public final class OrdersServer implements McpSyncToolRepository {

    /** The first argument that makes this program the order server. */
    public static final String ARGUMENT = "orders-server";

    private final JsonMapper json = JsonMapper.builder().build();
    private final Path file;
    private final McpSyncTool findOrder = McpSyncTool.of(
            Tool.builder("find_order", McpJsonDefaults.getMapper(), """
                    {"type": "object",
                     "properties": {
                       "query": {"type": "string", "description": "A customer's name or an order number"}},
                     "required": ["query"],
                     "additionalProperties": false}""")
                    .description("Find an order in the workshop's order book by customer name or order number. "
                            + "Returns the customer, the bike, what is paid and the tracking number.")
                    .build(),
            (context, request) -> McpSyncResponse.result(CallToolResult.builder()
                    .addContent(TextContent.builder(find((String) request.arguments().get("query"))).build())
                    .build()));

    private OrdersServer(Path file) {
        this.file = file;
    }

    /** The command line that starts this server: this program again, with another first argument and no shell. */
    public static List<String> command(Path file) {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString(); // the child has no PATH
        String classPath = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(entry -> Path.of(entry).toAbsolutePath().toString())
                .collect(Collectors.joining(File.pathSeparator)); // it has another working directory, too
        boolean packaged = classPath.endsWith(".jar") && !classPath.contains(File.pathSeparator);
        return Stream.concat(
                packaged ? Stream.of(java, "-jar", classPath)
                        : Stream.of(java, "-cp", classPath, "com.agenticsystemdesign.mcp.McpApplication"),
                Stream.of(ARGUMENT, file.toAbsolutePath().toString())).toList();
    }

    /** Serves until the host closes our input. */
    public static void serve(Path file) {
        PrintStream protocol = System.out;
        System.setOut(System.err); // stdout carries MCP messages and nothing else: a stray println would break it
        System.out.println("environment: " + new TreeSet<>(System.getenv().keySet())); // names only, never values
        McpServer server = McpServer.builder().serverInfo(Implementation.builder("brackwell-orders", "1.0").build())
                .feature(ToolsFeature.ofSync(new OrdersServer(file))).build();
        new StdioMcpTransport(server, McpJsonDefaults.getMapper(), System.in, protocol).start().block();
        System.err.println("input closed, the order server ends");
    }

    @Override
    public ToolsPage list(McpRequestContext context, String cursor) {
        return ToolsPage.of(List.of(findOrder.definition()));
    }

    @Override
    public McpSyncTool find(McpRequestContext context, String name) {
        return findOrder.definition().name().equals(name) ? findOrder : null;
    }

    private String find(String query) {
        String found = Arrays.stream(json.readValue(file, Order[].class)).filter(order -> order.matches(query))
                .map(Order::describe).collect(Collectors.joining("\n"));
        return found.isEmpty() ? "No order for " + query + "." : found;
    }

    private record Order(String number, String customer, String phone, String address, String bike, int price, int paid,
                         String trackingNumber) {

        /** The number, or any part of the name, as a word of the question. */
        boolean matches(String query) {
            List<String> words = List.of(query.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}-]+"));
            return words.contains(number.toLowerCase(Locale.ROOT))
                    || Arrays.stream(customer.toLowerCase(Locale.ROOT).split(" ")).anyMatch(words::contains);
        }

        String describe() {
            return String.format(Locale.ROOT, "Order %s. Customer: %s, phone %s, %s. Bike: %s. Price %,d pounds, "
                            + "paid %,d pounds, %,d pounds still to pay. Sent with Hollow Road Couriers, "
                            + "tracking number %s.",
                    number, customer, phone, address, bike, price, paid, price - paid, trackingNumber);
        }
    }
}
