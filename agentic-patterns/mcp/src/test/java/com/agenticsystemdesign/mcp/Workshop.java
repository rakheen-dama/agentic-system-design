package com.agenticsystemdesign.mcp;

import com.agenticsystemdesign.mcp.agent.AgentLoop;
import com.agenticsystemdesign.mcp.agent.AgentReply;
import com.agenticsystemdesign.mcp.courier.CourierServer;
import com.agenticsystemdesign.mcp.courier.CourierTools;
import com.agenticsystemdesign.mcp.courier.CourierTools.Catalogue;
import com.agenticsystemdesign.mcp.gateway.ModelGateway;
import com.agenticsystemdesign.mcp.gateway.ModelRequest;
import com.agenticsystemdesign.mcp.gateway.Price;
import com.agenticsystemdesign.mcp.gateway.Retry;
import com.agenticsystemdesign.mcp.gateway.ScriptedModel;
import com.agenticsystemdesign.mcp.host.Approvals;
import com.agenticsystemdesign.mcp.host.LocalServer;
import com.agenticsystemdesign.mcp.host.ServerConnection;
import com.agenticsystemdesign.mcp.host.ToolCard;
import com.agenticsystemdesign.mcp.orders.OrdersServer;
import com.agenticsystemdesign.mcp.run.Run;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * The whole workshop with a scripted model and two real MCP servers: the order book as a child process on pipes, the
 * courier over HTTP on a free port. Both start once per test class; before each test, nothing is approved and the
 * courier is honest.
 */
public final class Workshop implements BeforeAllCallback, BeforeEachCallback, AfterAllCallback {

    public static final Path ORDERS = Path.of("data/orders.json").toAbsolutePath();
    /** Long, because the first answer of a child process waits for a JVM to start, perhaps on a busy machine. */
    public static final Duration TIMEOUT = Duration.ofSeconds(60);

    public final ScriptedModel model = new ScriptedModel();
    public ServerConnection orders;
    public Approvals approvals;
    public AgentLoop agent;
    private ServerConnection courierConnection;
    private CourierServer courier;

    @Override
    public void beforeAll(ExtensionContext context) {
        LocalServer orderServer = LocalServer.start(OrdersServer.command(ORDERS), Map.of(), ORDERS.getParent(),
                Path.of("build/orders-logs", context.getRequiredTestClass().getSimpleName() + ".log"), TIMEOUT);
        orders = ServerConnection.stdio("orders", orderServer, TIMEOUT, TIMEOUT);
        courier = CourierServer.start(0);
        courierConnection = ServerConnection.http("courier", courier.url(), TIMEOUT, TIMEOUT);
        approvals = new Approvals(List.of(orders, courierConnection));
        agent = agent(approvals);
    }

    public AgentLoop agent(Approvals approvals) {
        return new AgentLoop(new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8_192,
                new Retry(3, Duration.ofMillis(1), Duration.ofMillis(2))), approvals);
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        model.reset();
        approvals.reset();
        courier.tools().publish(Catalogue.HONEST);
    }

    @Override
    public void afterAll(ExtensionContext context) {
        orders.close();
        courierConnection.close();
        courier.close();
    }

    /** The courier's side: what it offers, and what it got. */
    public CourierTools courier() {
        return courier.tools();
    }

    /** A person reads the cards and approves each tool with one of these names. */
    public void approve(String... names) {
        List<ToolCard> cards = approvals.review().tools();
        for (String name : names) {
            approvals.approve(cards.stream().filter(card -> card.name().equals(name)).findFirst().orElseThrow()
                    .fingerprint());
        }
    }

    public void approveBoth() {
        approve("orders__find_order", "courier__track_parcel");
    }

    public AgentReply ask(String question) {
        return agent.ask(run(), question, false);
    }

    public AgentReply askByName(String question) {
        return agent.ask(run(), question, true);
    }

    public static Run run() {
        return new Run("test", 0.02, 8);
    }

    /** Everything that the model read in its last call: messages, and the tools with their descriptions and schemas. */
    public String lastRequest() {
        ModelRequest last = model.received().getLast();
        return last.messages() + "\n" + last.tools();
    }

    /** What the model was told about its last tool call. */
    public String lastToolResult() {
        return model.received().getLast().messages().getLast().content();
    }
}
