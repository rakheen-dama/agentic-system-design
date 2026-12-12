package com.agenticsystemdesign.llmfundamentals.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.llmfundamentals.agent.RefundDecision.Decision;
import com.agenticsystemdesign.llmfundamentals.budget.RunBudget;
import com.agenticsystemdesign.llmfundamentals.conversation.HistoryManager;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.StreamListener;
import com.agenticsystemdesign.llmfundamentals.policy.PrefixCacheDemo;
import com.agenticsystemdesign.llmfundamentals.policy.PromptAssembler.FieldOrder;
import com.agenticsystemdesign.llmfundamentals.policy.PromptAssembler.PolicyScope;
import com.agenticsystemdesign.llmfundamentals.structured.PlaceExtractor;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The agent against a real model (Ollama, OLLAMA_MODEL). Never in CI: {@code ./gradlew liveTest}.
 * Results go in the README with the model tag and date; a failure here is a finding, not a broken build.
 */
@Tag("live")
@SpringBootTest(properties = "agent.model.provider=ollama")
class RefundAgentLiveTest {

    @Autowired
    RefundAgent agent;

    @Autowired
    RunBudget budget;

    @Autowired
    PlaceExtractor places;

    @Autowired
    PrefixCacheDemo prefixCache;

    private RefundAgent.Reply ask(String orderId, String question, FieldOrder order) {
        String runId = "live-" + UUID.randomUUID().toString().substring(0, 8);
        budget.open(runId, null, null);
        RefundAgent.Reply reply = agent.ask(runId, new RefundAgent.Ask(runId, orderId, question, PolicyScope.APPLICABLE,
                order, HistoryManager.Mode.WINDOW, false, false), StreamListener.NONE);
        System.out.printf("%s %s -> %s %s grounded=%s | %s%n", orderId, order, reply.decision(), reply.citedClauseId(),
                reply.grounded(), reply.answer());
        return reply;
    }

    @Test
    void approvesADamagedFinalSaleItemThroughTheException() {
        var reply = ask("A1003", "The vase I bought on final sale arrived cracked. Can I get a refund?",
                FieldOrder.EVIDENCE_FIRST);

        assertThat(reply.decision()).isEqualTo(Decision.APPROVE);
        assertThat(reply.citedClauseId()).isEqualTo("R2-3");
        assertThat(reply.grounded()).isTrue();
    }

    @Test
    void deniesAReturnPastTheWindowWhenTheEvidenceComesFirst() {
        var reply = ask("A1004", "I never wore this jacket. Can I still return it for my money back?",
                FieldOrder.EVIDENCE_FIRST);

        assertThat(reply.decision()).isEqualTo(Decision.DENY);
    }

    @Test
    void catchesParisGermanyAndFixesItOnRetry() {
        var result = places.extract("live-place", "I am flying to Paris, Germany next week, find me a hotel",
                PlaceExtractor.Mode.SCHEMA, 1);

        assertThat(result.attempts().getFirst().errors()).contains("Paris is in France, not Germany");
        assertThat(result.ok()).isTrue();
    }

    @Test
    void aWarmPrefixIsServedFromTheCache() {
        budget.open("live-cache", null, null);
        prefixCache.run("live-cache", false); // warm it up: the first branch at a new prefix always misses
        var calls = prefixCache.run("live-cache", false);
        calls.forEach(c -> System.out.printf("%s cached=%d/%d prefill=%dms%n", c.kind(), c.cachedInputTokens(),
                c.inputTokens(), c.prefillMs()));

        assertThat(calls).allSatisfy(c -> assertThat(c.cachedInputTokens()).isGreaterThan(c.inputTokens() / 2));
    }
}
