package com.agenticsystemdesign.evals.online;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.evals.AgentProperties;
import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.agent.VersionCatalog;
import com.agenticsystemdesign.evals.gateway.ModelException;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ModelRequest;
import com.agenticsystemdesign.evals.gateway.ModelResponse;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.review.ReviewQueue;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import com.agenticsystemdesign.evals.shop.Worlds;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A live conversation is recorded before money can move: every refund names a conversation that already exists, and
 * an agent that fails leaves its conversation IN_PROGRESS, its refunds traceable, and out of every count. A shadow
 * copy whose model was unavailable is not recorded as what the shadow would have done.
 */
@EvalsTest
class ConversationRecordHardeningTest {

    @Autowired
    SupportService support;

    @Autowired
    Experiments experiments;

    @Autowired
    OnlineMetrics metrics;

    @Autowired
    ReviewQueue reviews;

    @Autowired
    Feedback feedback;

    @Autowired
    Worlds worlds;

    @Autowired
    Conversations conversations;

    @Autowired
    ShadowRunner shadow;

    @Autowired
    AgentProperties props;

    @Autowired
    ShopSeeder seeder;

    @Autowired
    ModelRegistry registry;

    @Autowired
    VersionCatalog versions;

    @Autowired
    JdbcClient jdbc;

    LiveShop shop;
    ScriptedModel model;

    @BeforeEach
    void setUp() {
        seeder.seed();
        shop = new LiveShop(jdbc);
        model = registry.scripted(versions.get("v1-baseline").model().model());
        model.reset();
    }

    @Test
    void aLiveRefundNamesAConversationThatAlreadyExists() {
        String customer = shop.customer();
        String order = shop.order(customer, 12_000, "2026-12-02", false);
        List<String> statusWhenRefunded = new ArrayList<>();
        refundThen(order, request -> {
            statusWhenRefunded.add(jdbc.sql("""
                            select c.status from refunds r join conversations c using (conversation_id)
                            where r.order_id = ?""").param(order).query(String.class).single());
            return ScriptedModel.reply("Refunded $120.00.");
        });

        SupportService.Reply reply = support.chat(customer, "Please refund order " + order);
        assertThat(statusWhenRefunded).as("written before the agent ran").containsExactly("IN_PROGRESS");
        assertThat(status(reply.conversationId())).isEqualTo("DONE");
        assertThat(refundingConversation(order)).isEqualTo(reply.conversationId());

        // The foreign key: a refund naming a conversation that was never written is refused, and no money moves.
        String other = shop.order(customer, 12_000, "2026-12-02", false);
        assertThatThrownBy(() -> worlds.live("conv-never-written").payments().refund(other, 12_000))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(shop.status(other)).isEqualTo("DELIVERED");
        assertThat(shop.refunds(other)).isZero();
    }

    @Test
    void anAgentThatFailsLeavesItsConversationInProgressWithItsRefundsTraceable() {
        Experiments.Experiment experiment = experiments.start("v1-baseline", "v2-payment-result", 0, null);
        String customer = shop.customer();
        String order = shop.order(customer, 12_000, "2026-12-02", false);
        refundThen(order, request -> {
            throw new IllegalStateException("the agent's process failed after the refund");
        });

        String message = "Please refund order " + order;
        assertThatThrownBy(() -> support.chat(customer, message)).hasMessageContaining("failed after the refund");
        assertThat(shop.status(order)).isEqualTo("REFUNDED");
        String conversationId = refundingConversation(order);
        assertThat(status(conversationId)).isEqualTo("IN_PROGRESS");
        assertThat(jdbc.sql("select customer_id || ': ' || message from conversations where conversation_id = ?")
                .param(conversationId).query(String.class).single()).isEqualTo(customer + ": " + message);

        // Nothing reads it as a finished conversation: no metrics, no review item, no feedback on it.
        assertThat(metrics.of(experiment.experimentId()).arms()).allSatisfy(arm ->
                assertThat(arm.conversations()).isZero());
        assertThat(reviews.sample(experiment.experimentId(), 1, 100).picked()).isZero();
        assertThatThrownBy(() -> feedback.record(conversationId, Feedback.Rating.DOWN, null))
                .isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void aShadowRunWhoseModelIsUnavailableIsNotRecordedAsADivergence() {
        String customer = shop.customer();
        String order = shop.order(customer, 12_000, "2026-12-02", false);
        refundThen(order, request -> ScriptedModel.reply("Refunded $120.00."));
        Conversation live = conversations.find(support.chat(customer, "Please refund order " + order)
                .conversationId()).orElseThrow();

        for (int i = 0; i < props.retry().maxAttempts(); i++) {
            model.enqueueFailure(ModelException.forStatus(503, "Ollama returned 503: model is loading"));
        }
        shadow.run(new ShadowRunner.Task(live, versions.get("v3-eager")));
        assertThat(jdbc.sql("select count(*) from shadow_runs where conversation_id = ?")
                .param(live.conversationId()).query(Integer.class).single())
                .as("the live run refunded; an outage is not a shadow that wouldn't have").isZero();
    }

    /** The agent checks the order, refunds $120.00, and then its next turn is {@code next}. */
    private void refundThen(String order, Function<ModelRequest, ModelResponse> next) {
        model.enqueueToolCall("check_eligibility", "{\"order_id\": \"" + order + "\"}")
                .enqueueToolCall("issue_refund", "{\"order_id\": \"" + order + "\", \"amount\": 120.00}")
                .enqueue(next);
    }

    private String refundingConversation(String order) {
        return jdbc.sql("select conversation_id from refunds where order_id = ?").param(order).query(String.class)
                .single();
    }

    private String status(String conversationId) {
        return jdbc.sql("select status from conversations where conversation_id = ?").param(conversationId)
                .query(String.class).single();
    }
}
