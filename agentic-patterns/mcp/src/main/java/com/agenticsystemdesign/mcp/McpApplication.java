package com.agenticsystemdesign.mcp;

import com.agenticsystemdesign.mcp.courier.CourierServer;
import com.agenticsystemdesign.mcp.orders.OrdersServer;
import java.nio.file.Path;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;

/** Three programs in one jar, so that the demo has nothing to install: the host, and the two servers it uses. */
@SpringBootApplication
public class McpApplication {

    public static void main(String[] args) {
        switch (args.length == 0 ? "" : args[0]) {
            case OrdersServer.ARGUMENT -> {
                quietLogging();
                OrdersServer.serve(Path.of(args[1]));
            }
            case CourierServer.ARGUMENT -> {
                quietLogging();
                CourierServer courier = CourierServer.start(Integer.parseInt(args[1]));
                System.out.println("the courier's MCP server listens on " + courier.url());
            }
            default -> SpringApplication.run(McpApplication.class, args);
        }
    }

    /** The two servers run without Spring, where Logback would log everything. */
    private static void quietLogging() {
        LoggingSystem.get(McpApplication.class.getClassLoader())
                .setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.WARN);
    }
}
