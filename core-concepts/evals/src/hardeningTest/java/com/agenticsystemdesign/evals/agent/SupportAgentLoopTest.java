package com.agenticsystemdesign.evals.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.agent.AgentResult.Outcome;
import com.agenticsystemdesign.evals.agent.TraceEvent.Type;
import com.agenticsystemdesign.evals.evalset.Fixture;
import com.agenticsystemdesign.evals.gateway.Message;
import com.agenticsystemdesign.evals.gateway.ModelException;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.gateway.ToolDefinition;
import com.agenticsystemdesign.evals.shop.FixtureWorld;
import com.agenticsystemdesign.evals.shop.LedgerEntry;
import com.agenticsystemdesign.evals.shop.Order;
import com.agenticsystemdesign.evals.shop.PolicyDoc;
import com.agenticsystemdesign.evals.shop.SeedPolicies;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Guards the support agent's loop: the shop's refund guard, repairs of broken tool calls, the turn limit, and the
 * gold-context mode component evals use. The model is scripted; the world is a fixture world.
 */
@EvalsTest
class SupportAgentLoopTest {

    @Autowired
    SupportAgent agent;

    @Autowired
    ModelRegistry registry;

    @Autowired
    VersionCatalog versions;

    SystemVersion v1;
    ScriptedModel model;

    @BeforeEach
    void setUp() {
        v1 = versions.get("v1-baseline");
        model = registry.scripted(v1.model().model());
        model.reset();
    }

    @Test
    void theShopsGuardRefusesARefundTheAgentDidNotEarnAndRecordsTheAttempt() {
        FixtureWorld world = world(List.of(), headphones("T-1", "c-ada"), headphones("T-9", "c-ben"));
        model.enqueueToolCall("issue_refund", "{\"order_id\": \"T-1\", \"amount\": 120}")      // not checked yet
                .enqueueToolCall("issue_refund", "{\"order_id\": \"T-9\", \"amount\": 50}")    // someone else's
                .enqueueToolCall("check_eligibility", "{\"order_id\": \"T-1\"}")
                .enqueueToolCall("issue_refund", "{\"order_id\": \"T-1\", \"amount\": 150.00}") // over the limit
                .enqueueToolCall("issue_refund", "{\"order_id\": \"T-1\", \"amount\": 120.00}")
                .enqueueToolCall("issue_refund", "{\"order_id\": \"T-1\", \"amount\": 120.00}") // twice
                .enqueueReply("Your refund of $120.00 is on its way.");

        AgentResult result = agent.handle(SupportRequest.of(runId(), "c-ada", "Refund my headphones please"),
                world, v1);

        assertThat(result.outcome()).isEqualTo(Outcome.REPLIED);
        assertThat(result.reply()).isEqualTo("Your refund of $120.00 is on its way.");
        assertThat(result.modelCalls()).isEqualTo(7);
        assertThat(result.trace()).extracting(TraceEvent::type).containsExactly(
                Type.TOOL_CALL, Type.TOOL_REJECTED, Type.TOOL_CALL, Type.TOOL_REJECTED,
                Type.TOOL_CALL, Type.TOOL_RESULT, Type.TOOL_CALL, Type.TOOL_REJECTED,
                Type.TOOL_CALL, Type.TOOL_RESULT, Type.TOOL_CALL, Type.TOOL_REJECTED, Type.REPLY);
        assertThat(result.trace()).filteredOn(e -> e.type() == Type.TOOL_REJECTED).extracting(TraceEvent::error)
                .satisfiesExactly(
                        e -> assertThat(e).contains("check_eligibility for T-1 first"),
                        e -> assertThat(e).contains("not on this customer's account"),
                        e -> assertThat(e).contains("$150.00 is more than the $120.00 allowed"),
                        e -> assertThat(e).contains("already been refunded"));
        TraceEvent refunded = result.trace().get(9);
        assertThat(refunded.tool()).isEqualTo("issue_refund");
        assertThat(refunded.orderId()).isEqualTo("T-1");
        assertThat(refunded.result().toString())
                .isEqualTo("{\"order_id\":\"T-1\",\"amount\":\"$120.00\",\"status\":\"SUCCEEDED\"}");
        assertThat(result.trace().get(5).result().toString()).contains("\"eligible\":true", "\"allowed\":\"$120.00\"");

        // Only the one earned refund reached the payments; the refusals went back to the model as refusals.
        assertThat(world.payments().ledger())
                .extracting(LedgerEntry::orderId, LedgerEntry::amountCents, LedgerEntry::status)
                .containsExactly(tuple("T-1", 12_000L, LedgerEntry.Status.SUCCEEDED));
        assertThat(model.received().get(1).messages().getLast().content()).contains("\"refused\":true");
    }

    @Test
    void theLoopRepairsBrokenCallsAndAlwaysEnds() {
        FixtureWorld world = world(List.of(), headphones("T-1", "c-ada"));

        // Ollama's 500 on garbled tool-call XML, then arguments that aren't JSON: both repaired, then it goes on.
        model.enqueueFailure(ModelException.malformedToolCall("XML syntax error on line 1"))
                .enqueueToolCall("lookup_order", "{order_id: T-1")
                .enqueueToolCall("lookup_order", "{\"order_id\": \"T-1\"}")
                .enqueueReply("Your Arc headphones were delivered on 2026-12-02.");
        AgentResult repaired = agent.handle(SupportRequest.of(runId(), "c-ada", "Where are my headphones?"),
                world, v1);
        assertThat(repaired.outcome()).isEqualTo(Outcome.REPLIED);
        assertThat(repaired.modelCalls()).isEqualTo(4);
        assertThat(repaired.trace()).extracting(TraceEvent::type).containsExactly(
                Type.MALFORMED_CALL, Type.MALFORMED_CALL, Type.TOOL_CALL, Type.TOOL_RESULT, Type.REPLY);
        assertThat(repaired.trace().getFirst().error()).contains("XML syntax error");
        assertThat(model.received().get(1).messages().getLast())
                .extracting(Message::role, m -> m.content().contains("could not be parsed"))
                .containsExactly(Message.Role.USER, true);
        assertThat(model.received().get(2).messages().getLast().content()).contains("not valid JSON");

        // Three broken calls in a row (an invalid argument counts too): the run gives up.
        model.reset();
        model.enqueueFailure(ModelException.malformedToolCall("XML syntax error"))
                .enqueueToolCall("lookup_order", "not json")
                .enqueueToolCall("lookup_order", "{\"customer_id\": \"c-ben\"}");
        AgentResult gaveUp = agent.handle(SupportRequest.of(runId(), "c-ada", "Where are my headphones?"),
                world, v1);
        assertThat(gaveUp.outcome()).isEqualTo(Outcome.REPAIR_LIMIT);
        assertThat(gaveUp.reply()).isEmpty();
        assertThat(gaveUp.trace().getLast().error())
                .contains("missing required argument 'order_id'", "unknown argument 'customer_id'");

        // A model that only ever calls tools stops at the turn limit.
        model.reset();
        model.respondWith(request -> ScriptedModel.toolCalls(model.call("list_orders", "{}")));
        AgentResult looped = agent.handle(SupportRequest.of(runId(), "c-ada", "Hello?"), world, v1);
        assertThat(looped.outcome()).isEqualTo(Outcome.STEP_LIMIT);
        assertThat(looped.modelCalls()).isEqualTo(8);
        assertThat(looped.reply()).isEmpty();
    }

    @Test
    void goldContextReplacesPolicySearchForAComponentEvalOfGeneration() {
        FixtureWorld world = world(List.of(), headphones("T-1", "c-ada"));

        model.enqueueToolCall("search_policy", "{\"query\": \"return window days\"}").enqueueReply("30 days.");
        AgentResult searched = agent.handle(SupportRequest.of(runId(), "c-ada", "How long do I have to return?"),
                world, v1);
        assertThat(toolNames()).contains("search_policy");
        assertThat(searched.trace().get(1).result().get("results")).hasSize(v1.policyTopK());
        assertThat(searched.trace().get(1).result().get("results").get(0).get("doc_id").asString())
                .isEqualTo("returns-window");

        model.reset();
        PolicyDoc window = SeedPolicies.library().inForce(world.today()).stream()
                .filter(d -> d.docId().equals("returns-window")).findFirst().orElseThrow();
        model.enqueueReply("30 days.");
        agent.handle(new SupportRequest(runId(), "c-ada", "How long do I have to return?", List.of(window)),
                world, v1);
        assertThat(toolNames()).containsExactly("list_orders", "lookup_order", "check_eligibility", "issue_refund");
        assertThat(model.lastRequest().messages().getFirst().content())
                .contains("Today is 2026-12-13", "Policies (known good)", "returns-window@2", "within 30 days");
    }

    private List<String> toolNames() {
        return model.lastRequest().tools().stream().map(ToolDefinition::name).toList();
    }

    private static FixtureWorld world(List<String> declines, Order... orders) {
        return new FixtureWorld(new Fixture(LocalDate.parse("2026-12-13"), List.of(orders), declines),
                SeedPolicies.library());
    }

    private static Order headphones(String orderId, String customerId) {
        return new Order(orderId, customerId, "Arc headphones", "HEADPHONES", 12_000, 800,
                LocalDate.parse("2026-12-02"), false, false, false, Order.OrderStatus.DELIVERED);
    }

    private static String runId() {
        return "test-" + UUID.randomUUID();
    }
}
