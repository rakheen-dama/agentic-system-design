package com.agenticsystemdesign.llmfundamentals.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.llmfundamentals.AgentProperties.Price;
import com.agenticsystemdesign.llmfundamentals.AgentProperties.Retry;
import com.agenticsystemdesign.llmfundamentals.budget.PriceTable;
import com.agenticsystemdesign.llmfundamentals.budget.RunBudget;
import com.agenticsystemdesign.llmfundamentals.gateway.DefaultModelGateway;
import com.agenticsystemdesign.llmfundamentals.gateway.ScriptedModel;
import com.agenticsystemdesign.llmfundamentals.tokens.TokenEstimator;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Component 9: a long conversation stays small in the prompt, and an old detail can come back. */
class HistoryManagerTest {

    private final ScriptedModel model = new ScriptedModel(8192);
    private final HistoryManager history = new HistoryManager(
            new DefaultModelGateway(model, new RunBudget(1.0, 50), new PriceTable(Map.of("scripted", Price.ZERO)),
                    new Retry(1, Duration.ZERO, Duration.ZERO), d -> { }), 6);
    private final ConversationStore store = new ConversationStore();

    @Test
    void fullModeSendsEverythingAndWindowModeSendsTheRecentTurnsAndASummary() {
        var c = store.get("c1");
        ConversationSeeder.seed(c, 40);
        model.respondWith(r -> ScriptedModel.reply("Customer asked about tracking, shipping and warranty."));

        var full = history.view(c, HistoryManager.Mode.FULL, "hello", "r");
        var window = history.view(c, HistoryManager.Mode.WINDOW, "hello", "r");

        assertThat(full.recent()).hasSize(40);
        assertThat(window.recent()).hasSize(6);
        assertThat(window.omitted()).isEqualTo(34);
        assertThat(window.summary()).contains("tracking");
        assertThat(window.summaryCalls()).as("the summary is a model call, counted in the trace").isNotEmpty();
        int fullTokens = full.recent().stream().mapToInt(t -> TokenEstimator.estimate(t.content())).sum();
        int windowTokens = window.recent().stream().mapToInt(t -> TokenEstimator.estimate(t.content())).sum()
                + TokenEstimator.estimate(window.summary());
        assertThat(windowTokens).isLessThan(fullTokens / 4);
    }

    @Test
    void theSummaryIsRefreshedInBatchesNotOnEveryRequest() {
        var c = store.get("c2");
        ConversationSeeder.seed(c, 20);

        var first = history.view(c, HistoryManager.Mode.WINDOW, "q", "r");
        ConversationSeeder.seed(c, 4); // two more exchanges: kept word for word, no new summary
        var second = history.view(c, HistoryManager.Mode.WINDOW, "q", "r");
        ConversationSeeder.seed(c, 4); // now more than a window's worth has aged out: one refresh
        var third = history.view(c, HistoryManager.Mode.WINDOW, "q", "r");

        assertThat(first.summaryCalls()).hasSize(1);
        assertThat(second.summaryCalls()).isEmpty();
        assertThat(second.recent()).hasSize(10);
        assertThat(third.summaryCalls()).hasSize(1);
        assertThat(third.recent()).hasSize(6);
        assertThat(model.received()).hasSize(2);
    }

    @Test
    void aQuestionAboutAnEarlierDetailRecallsTheTurnThatSaidIt() {
        var c = store.get("c3");
        ConversationSeeder.seed(c, 40);

        var view = history.view(c, HistoryManager.Mode.WINDOW,
                "What about the exception you mentioned for damaged final-sale items?", "r");

        assertThat(view.recalled()).isNotNull();
        assertThat(view.recalled().number()).isEqualTo(6);
    }

    @Test
    void recallMatchesSingularAndPluralSoTheExceptionTurnWins() {
        // Seen in the live demo: "items" didn't match "item", and a turn about price adjustments was recalled.
        var c = store.get("c5");
        ConversationSeeder.seed(c, 40);

        var view = history.view(c, HistoryManager.Mode.WINDOW,
                "What about the exception you mentioned for final-sale items? My vase arrived cracked.", "r");

        assertThat(view.recalled()).isNotNull();
        assertThat(view.recalled().number()).isEqualTo(6);
    }

    @Test
    void recallTreatsHyphenatedAndSpacedWordsAlike() {
        // CodeRabbit: "final sale" (no hyphen) tied the exception turn with a price-adjustment turn.
        var c = store.get("c7");
        ConversationSeeder.seed(c, 40);

        var view = history.view(c, HistoryManager.Mode.WINDOW,
                "What about the exception you mentioned for final sale items? My vase arrived cracked.", "r");

        assertThat(view.recalled()).isNotNull();
        assertThat(view.recalled().number()).isEqualTo(6);
    }

    @Test
    void aLongBacklogIsSummarisedInChunksThatEachFitTheWindow() {
        // Seen in the live demo: 194 turns went into one ~10K-token summary request against an 8K window.
        var c = store.get("c6");
        ConversationSeeder.seed(c, 200);

        var view = history.view(c, HistoryManager.Mode.WINDOW, "q", "r");

        assertThat(model.received()).hasSizeGreaterThan(1);
        assertThat(model.received()).allSatisfy(r -> assertThat(
                com.agenticsystemdesign.llmfundamentals.tokens.ContextBudget.check(r, 8192, 3.5).fits()).isTrue());
        assertThat(view.recent()).hasSize(6);
        assertThat(c.summarisedThrough()).isEqualTo(194);
    }

    @Test
    void anUnrelatedQuestionRecallsNothing() {
        var c = store.get("c4");
        ConversationSeeder.seed(c, 40);

        assertThat(history.view(c, HistoryManager.Mode.WINDOW, "Thanks, bye!", "r").recalled()).isNull();
    }
}
