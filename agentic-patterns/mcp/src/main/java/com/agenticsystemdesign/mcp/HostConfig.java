package com.agenticsystemdesign.mcp;

import com.agenticsystemdesign.mcp.agent.AgentLoop;
import com.agenticsystemdesign.mcp.gateway.ModelGateway;
import com.agenticsystemdesign.mcp.host.Approvals;
import com.agenticsystemdesign.mcp.host.LocalServer;
import com.agenticsystemdesign.mcp.host.ServerConnection;
import com.agenticsystemdesign.mcp.orders.OrdersServer;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The host's two servers, and the loop that uses them. Spring closes the connections, which ends the child process. */
@Configuration(proxyBeanMethods = false)
class HostConfig {

    /** Ours: it reads a file on this machine, so it runs here, and it gets no variable of our environment. */
    @Bean
    ServerConnection orders(@Value("${workshop.orders-file}") Path file, @Value("${workshop.orders-log}") Path log,
                            @Value("${workshop.round-timeout}") Duration roundTimeout,
                            @Value("${workshop.call-timeout}") Duration callTimeout) {
        LocalServer server = LocalServer.start(OrdersServer.command(file), Map.of(),
                file.toAbsolutePath().getParent(), log, Duration.ofSeconds(5));
        return ServerConnection.stdio("orders", server, roundTimeout, callTimeout);
    }

    /** Another company's: it runs on their machine, and we know it by its URL. */
    @Bean
    ServerConnection courier(@Value("${workshop.courier-url}") String url,
                             @Value("${workshop.round-timeout}") Duration roundTimeout,
                             @Value("${workshop.call-timeout}") Duration callTimeout) {
        return ServerConnection.http("courier", url, roundTimeout, callTimeout);
    }

    @Bean
    Approvals approvals(ServerConnection orders, ServerConnection courier) {
        return new Approvals(List.of(orders, courier));
    }

    @Bean
    AgentLoop agentLoop(ModelGateway gateway, Approvals approvals) {
        return new AgentLoop(gateway, approvals);
    }
}
