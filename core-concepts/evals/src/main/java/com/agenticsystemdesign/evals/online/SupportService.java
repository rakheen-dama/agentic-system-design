package com.agenticsystemdesign.evals.online;

import com.agenticsystemdesign.evals.EvalsProperties;
import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.SupportAgent;
import com.agenticsystemdesign.evals.agent.SupportRequest;
import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.grade.CheckResult;
import com.agenticsystemdesign.evals.grade.CodeGraders;
import com.agenticsystemdesign.evals.shop.ShopStore;
import com.agenticsystemdesign.evals.shop.World;
import com.agenticsystemdesign.evals.shop.Worlds;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * One live customer message, end to end: route, snapshot what the agent will see, record the conversation (with the
 * exact version that will serve it and its arm) before money can move, run the agent in the live shop, complete the
 * conversation with its online checks, reply, and only then hand a copy to the shadow. If the agent fails, the
 * conversation stays IN_PROGRESS, and any refund it made still names it.
 */
@Component
public class SupportService {

    /** What the customer gets back (plus the ids a demo needs to follow the conversation). */
    public record Reply(String conversationId, String reply, String versionId, String arm) { }

    private final VersionRouter router;
    private final SupportAgent agent;
    private final Worlds worlds;
    private final ShopStore shop;
    private final Conversations conversations;
    private final ShadowRunner shadow;
    private final EvalsProperties props;

    public SupportService(VersionRouter router, SupportAgent agent, Worlds worlds, ShopStore shop,
                          Conversations conversations, ShadowRunner shadow, EvalsProperties props) {
        this.router = router;
        this.agent = agent;
        this.worlds = worlds;
        this.shop = shop;
        this.conversations = conversations;
        this.shadow = shadow;
        this.props = props;
    }

    /** @throws NoSuchElementException for a customer the shop doesn't know */
    public Reply chat(String customerId, String message) {
        if (shop.customerName(customerId).isEmpty()) {
            throw new NoSuchElementException("no customer " + customerId);
        }
        VersionRouter.Route route = router.route(customerId);
        String conversationId = UUID.randomUUID().toString();
        WorldSnapshot snapshot = new WorldSnapshot(props.shop().today(), shop.list(customerId));
        conversations.begin(conversationId, customerId, route, message, snapshot);

        World world = worlds.live(conversationId);
        AgentResult result = agent.handle(SupportRequest.of(conversationId, customerId, message), world,
                route.version());
        List<CheckResult> checks = CodeGraders.online(result, world.payments().ledger());

        Conversation c = new Conversation(conversationId, customerId, route.experimentId(),
                route.arm() == null ? null : route.arm().name(), route.version().id(), message, result.reply(),
                result.outcome(), firstOrderTouched(result.trace()), result.trace(), snapshot);
        conversations.complete(c, result, checks);

        if (route.shadow() != null) {
            shadow.submit(c, route.shadow()); // committed above; returns at once, whatever the queue holds
        }
        return new Reply(conversationId, result.reply(), route.version().id(), c.arm());
    }

    /** The order the conversation was about: the first one any tool call named. */
    static String firstOrderTouched(List<TraceEvent> trace) {
        return trace.stream().filter(e -> e.type() == TraceEvent.Type.TOOL_CALL).map(TraceEvent::orderId)
                .filter(Objects::nonNull).findFirst().orElse(null);
    }
}
