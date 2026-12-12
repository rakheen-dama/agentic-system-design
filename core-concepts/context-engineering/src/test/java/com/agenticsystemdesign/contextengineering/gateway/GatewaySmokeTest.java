package com.agenticsystemdesign.contextengineering.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.contextengineering.AgentProperties.Price;
import com.agenticsystemdesign.contextengineering.AgentProperties.Retry;
import com.agenticsystemdesign.contextengineering.budget.BudgetExceededException;
import com.agenticsystemdesign.contextengineering.budget.PriceTable;
import com.agenticsystemdesign.contextengineering.budget.RunBudget;
import com.agenticsystemdesign.contextengineering.ledger.ContextLedger;
import com.agenticsystemdesign.contextengineering.tokens.ContextOverflowException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Component 1 (gateway) and 2 (ledger): limits hold before sending, every call is recorded by section. */
class GatewaySmokeTest {

    static final Price PRICE = new Price(0.10, 0.50, 0.01, 0.125, "test");
    static final ToolDefinition TOOL = new ToolDefinition("lookup_order", "Look up an order.",
            JsonMapper.builder().build().readTree("{\"type\":\"object\",\"properties\":{\"order_id\":{\"type\":\"string\"}}}"));

    final ScriptedModel model = new ScriptedModel(8192);
    final ContextLedger ledger = new ContextLedger(4.0);
    final List<Duration> slept = new ArrayList<>();

    DefaultModelGateway gateway(double budgetUsd, int window) {
        ScriptedModel m = window == 8192 ? model : new ScriptedModel(window);
        return new DefaultModelGateway(m, new RunBudget(budgetUsd, 10), new PriceTable(Map.of("scripted", PRICE)),
                new Retry(3, Duration.ofMillis(10), Duration.ofMillis(100)), slept::add, ledger);
    }

    @Test
    void refusesACallThatCouldBreakTheBudgetBeforeSendingIt() {
        var gateway = gateway(0.000001, 8192);
        assertThatThrownBy(() -> gateway.complete(ModelRequest.of("r1", "t", List.of(Message.user("hello")))))
                .isInstanceOf(BudgetExceededException.class);
        assertThat(model.received()).isEmpty();
    }

    @Test
    void refusesARequestThatDoesNotFitTheWindow() {
        var gateway = gateway(1.0, 300);
        var request = ModelRequest.of("r1", "t", List.of(Message.user("word ".repeat(400)))).withMaxOutputTokens(100);
        assertThatThrownBy(() -> gateway.complete(request)).isInstanceOf(ContextOverflowException.class);
    }

    @Test
    void retriesARateLimitWithBackoffThenSucceeds() {
        var gateway = gateway(1.0, 8192);
        model.enqueueFailure(ModelException.forStatus(429, Duration.ofMillis(50), "slow down")).enqueueReply("ok");
        var r = gateway.complete(ModelRequest.of("r1", "t", List.of(Message.user("hi"))));
        assertThat(r.content()).isEqualTo("ok");
        assertThat(slept).hasSize(1);
        assertThat(slept.getFirst()).isGreaterThanOrEqualTo(Duration.ofMillis(50));
    }

    @Test
    void ledgerRecordsTheExactInputSplitBySection() {
        var gateway = gateway(1.0, 8192);
        model.enqueueReply("fine");
        gateway.complete(ModelRequest.of("r2", "support-turn", List.of(Message.system("You help."),
                Message.user("Order A2207, delivered 41 days ago.").withSection("preload"),
                Message.user("Can I return it?").withSection("customer"))).withTools(List.of(TOOL)));
        var entry = ledger.calls("r2").getFirst();
        assertThat(entry.sections()).containsOnlyKeys("tool-definitions", "system", "preload", "customer");
        assertThat(entry.tools()).containsExactly("lookup_order");
        assertThat(ContextLedger.render(entry.request()))
                .contains("<|system|>", "Available tools:", "lookup_order", "41 days ago", "<|assistant|>");
    }

    @Test
    void scriptedPrefixCacheRewardsAppendingAndPunishesEditing() {
        var gateway = gateway(1.0, 8192);
        List<Message> base = List.of(Message.system("Stable instructions. ".repeat(40)),
                Message.user("Status: not created. ".repeat(10)), Message.assistant("Noted."));
        gateway.complete(ModelRequest.of("r3", "warm", base));
        List<Message> appended = new ArrayList<>(base);
        appended.add(Message.user("Update: created."));
        int cachedAppend = gateway.complete(ModelRequest.of("r3", "append", appended)).usage().cachedInputTokens();
        List<Message> edited = new ArrayList<>(List.of(base.get(0), Message.user("Status: created. ".repeat(10)),
                base.get(2), Message.user("Update: created.")));
        int cachedEdit = gateway.complete(ModelRequest.of("r3", "edit", edited)).usage().cachedInputTokens();
        assertThat(cachedAppend).isGreaterThan(cachedEdit);
        assertThat(cachedEdit).isPositive(); // the system prompt before the edit is still a match
    }
}
