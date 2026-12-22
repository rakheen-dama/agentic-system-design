package com.agenticsystemdesign.mcp.host;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.mcp.Workshop;
import com.agenticsystemdesign.mcp.orders.OrdersServer;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LocalServerTest {

    @Test
    void theLocalServerSeesNothingOfOurEnvironment() throws IOException {
        assertThat(System.getenv()).as("the host's own").containsKeys("WORKSHOP_SECRET", "PATH", "HOME");
        Path log = Path.of("build/orders-logs/LocalServerTest.log");
        LocalServer server = LocalServer.start(OrdersServer.command(Workshop.ORDERS), Map.of("SHOP", "Brackwell"),
                Workshop.ORDERS.getParent(), log, Workshop.TIMEOUT);
        try (ServerConnection orders = ServerConnection.stdio("orders", server, Workshop.TIMEOUT, Workshop.TIMEOUT)) {
            assertThat(orders.list()).as("it works without them").extracting(Tool::name).containsExactly("find_order");

            String environment = Files.readAllLines(log).stream().filter(line -> line.startsWith("environment: "))
                    .findFirst().orElseThrow();
            assertThat(environment).as("what we gave it, and nothing that we didn't").contains("SHOP")
                    .doesNotContain("WORKSHOP_SECRET", "PATH", "HOME").as("names, no values").doesNotContain("Brackwell");
            assertThat(orders.identity()).as("a person reads what runs, and where, and which variables it gets")
                    .startsWith("cd " + Workshop.ORDERS.getParent() + " && env -i SHOP=… ")
                    .endsWith("orders-server " + Workshop.ORDERS).doesNotContain("Brackwell", "sha256");
            Tool tool = orders.list().getFirst();
            assertThat(orders.fingerprint(tool)).as("the values count, under a key that nobody can read off the card")
                    .isNotEqualTo(Fingerprint.of("orders", orders.identity(), tool));
        }
        assertThat(server.isRunning()).as("it ends with its connection").isFalse();
        assertThat(Files.readString(log)).as("by itself, when its input closed").contains("the order server ends");
    }
}
