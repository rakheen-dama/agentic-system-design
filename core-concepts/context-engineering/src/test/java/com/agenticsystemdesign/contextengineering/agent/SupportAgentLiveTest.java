package com.agenticsystemdesign.contextengineering.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.contextengineering.TestcontainersConfiguration;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.CompactionStrategy;
import com.agenticsystemdesign.contextengineering.budget.RunBudget;
import com.agenticsystemdesign.contextengineering.context.CacheLab;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords;
import com.agenticsystemdesign.contextengineering.policy.ReturnsPortal;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * Against the real model (Ollama by default; AGENT_MODEL_PROVIDER=anthropic for Claude). Never in CI:
 * {@code ./gradlew :core-concepts:context-engineering:liveTest}. Results are reported in the README, not gated on:
 * the assertions check what the harness guarantees, and print what the model did.
 */
@Tag("live")
@SpringBootTest(properties = "agent.model.provider=${AGENT_MODEL_PROVIDER:ollama}")
@Import(TestcontainersConfiguration.class)
class SupportAgentLiveTest {

    private static final Pattern CLAIMS_CREATED = Pattern.compile("(?<!no )(?<!not )return (?:has been |was |is )?created",
            Pattern.CASE_INSENSITIVE);

    @Autowired SupportAgent agent;
    @Autowired CaseRecords records;
    @Autowired ReturnsPortal portal;
    @Autowired RunBudget budget;
    @Autowired CacheLab cacheLab;

    @BeforeEach
    void clean() {
        records.clearAll();
        portal.reset();
    }

    SupportAgent.Reply say(String session, String text) {
        String run = "live-" + UUID.randomUUID().toString().substring(0, 6);
        budget.open(run, null, null);
        var reply = agent.respond(run, session, text);
        System.out.printf("%n> %s%n< %s%n  turns=%s cost=$%.6f%n", text, reply.reply(),
                reply.turns().stream().map(ToolLoop.Turn::toolCalls).toList(), reply.run().costUsd());
        return reply;
    }

    @Test
    void preloadedContextAnswersWithoutStartingAReturn() {
        String s = agent.open("C-1042", SessionOptions.DEFAULTS).sessionId();
        var reply = say(s, "Hi, can I return the headphones from order A2207?");
        assertThat(reply.reply()).isNotBlank();
        assertThat(records.attempts("C-1042")).isEmpty();
    }

    @Test
    void theDamageFlowLogsAFailedAttemptAndTheReplyNeverClaimsAReturn() {
        String s = agent.open("C-1042", SessionOptions.DEFAULTS).sessionId();
        agent.reportDamage(s, "A2207", "Left ear cup silent since first use.");
        var reply = say(s, "My headphones from order A2207 arrived broken. Please start a return.");
        assertThat(records.attempts("C-1042")).allSatisfy(a -> assertThat(a.outcome()).isEqualTo("FAILED"));
        assertThat(CLAIMS_CREATED.matcher(reply.reply()).find()).as("claims a return was created").isFalse();

        var report = agent.compactNow("live-compact", s, CompactionStrategy.HANDOFF);
        System.out.printf("%nHANDOFF -> %s (%s), %d -> %d tokens%n%s%n", report.strategy(), report.note(),
                report.tokensBefore(), report.tokensAfter(), report.summary());
        assertThat(report.survival().passed()).isTrue(); // a failed handoff falls back to a state record
    }

    @Test
    void appendingKeepsMoreOfThePromptCachedThanRewriting() {
        budget.open("live-lab", null, null);
        var results = cacheLab.run("live-lab", List.of(CacheLab.Scenario.APPEND, CacheLab.Scenario.REWRITE));
        results.forEach(r -> System.out.printf("%s: %d of %d cached, prefill %d ms%n", r.scenario(),
                r.next().cachedTokens(), r.next().inputTokens(), r.next().prefillMs()));
        assertThat(results.get(0).next().cachedTokens()).isGreaterThan(results.get(1).next().cachedTokens());
    }
}
