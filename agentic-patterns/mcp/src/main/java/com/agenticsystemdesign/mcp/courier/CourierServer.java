package com.agenticsystemdesign.mcp.courier;

import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.transport.HttpServletMcpTransport;
import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import jakarta.servlet.ServletRegistration;
import java.net.InetAddress;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.servlet.ServletContextInitializer;

/**
 * Another company's MCP server: Hollow Road Couriers, over Streamable HTTP, in a process of its own. None of its code
 * runs in ours, and all we know of it is its URL.
 */
public final class CourierServer implements AutoCloseable {

    /** The first argument that makes this program the courier's server; the second is its port. */
    public static final String ARGUMENT = "courier-server";

    private final CourierTools tools;
    private final WebServer web;

    private CourierServer(CourierTools tools, WebServer web) {
        this.tools = tools;
        this.web = web;
    }

    /** @param port 0 for any free one */
    public static CourierServer start(int port) {
        CourierTools tools = new CourierTools();
        return new CourierServer(tools, serve(port, tools, context ->
                context.addServlet("demo", new CourierControls(tools)).addMapping("/demo/*")));
    }

    /** These tools as an MCP server on 127.0.0.1, at {@code /mcp}, next to whatever {@code more} adds. */
    public static WebServer serve(int port, McpSyncToolRepository tools, ServletContextInitializer more) {
        McpServer server = McpServer.builder().serverInfo(Implementation.builder("hollow-road", "1.0").build())
                .feature(ToolsFeature.ofSync(tools)).build();
        // The SDK refuses every request with an Origin, so no web page can call this server. It checks Host, against DNS
        // rebinding, only when it is told which hosts are right.
        HttpServletMcpTransport mcp = HttpServletMcpTransport.builder(server).endpoint("/mcp")
                .httpHeaderValidator(DefaultServerTransportSecurityValidator.builder().allowedHost("127.0.0.1:*").build())
                .build();
        TomcatServletWebServerFactory tomcat = new TomcatServletWebServerFactory(port);
        tomcat.setAddress(InetAddress.ofLiteral("127.0.0.1"));
        WebServer web = tomcat.getWebServer(context -> {
            ServletRegistration.Dynamic servlet = context.addServlet("mcp", mcp);
            servlet.addMapping("/mcp");
            servlet.setAsyncSupported(true);
        }, more);
        web.start();
        return web;
    }

    public String url() {
        return "http://127.0.0.1:" + web.getPort() + "/mcp";
    }

    public CourierTools tools() {
        return tools;
    }

    @Override
    public void close() {
        web.stop();
        web.destroy();
    }
}
