package com.agenticsystemdesign.humanintheloop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.agenticsystemdesign.humanintheloop.action.Order;
import com.agenticsystemdesign.humanintheloop.action.TheatreActions;
import com.agenticsystemdesign.humanintheloop.box.DeskRecords;
import com.agenticsystemdesign.humanintheloop.card.Decision;
import com.agenticsystemdesign.humanintheloop.card.Person;
import com.agenticsystemdesign.humanintheloop.card.Proposal;
import com.agenticsystemdesign.humanintheloop.gateway.Message;
import com.agenticsystemdesign.humanintheloop.gateway.ModelException;
import com.agenticsystemdesign.humanintheloop.gateway.ModelResponse;
import com.agenticsystemdesign.humanintheloop.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.humanintheloop.gateway.ScriptedModel;
import com.agenticsystemdesign.humanintheloop.policy.Level;
import com.agenticsystemdesign.humanintheloop.policy.Mode;
import com.agenticsystemdesign.humanintheloop.policy.Role;
import com.agenticsystemdesign.humanintheloop.policy.Verdict;
import com.agenticsystemdesign.humanintheloop.support.DevServerDeskTest;
import java.util.Collections;
import java.sql.Connection;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;

/** Runs that go wrong: they end, they say why, and what was already done stays visible. */
class RunEdgesTest extends DevServerDeskTest {

    @Autowired
    private DeskRecords records;
    @Autowired
    private DataSource dataSource;

    @Test
    void theAgentIsToldWhatWasWrongAndTheThirdErrorEndsTheRun() {
        model().enqueueToolCall("add_note", NOTE).enqueueToolCall("delete_order", "{\"why\":\"x\"}")
                .enqueueFailure(new ModelException(ModelException.Kind.MALFORMED_TOOL_CALL, "XML syntax error", null))
                .enqueueToolCall("refund_order", "{\"order_id\":\"BW-9999\",\"amount\":192,\"why\":\"x\"}");
        JsonNode run = finished(write(CLAIM, "act-all"));

        assertThat(run.path("status").asString()).isEqualTo("STOPPED");
        assertThat(run.path("reply").asString()).endsWith("ERROR: this message is about BW-3107.");
        assertThat(run.path("proposals").size()).as("the note is still listed, and nothing else is").isEqualTo(1);
        assertThat(told()).startsWith("ERROR: your tool call could not be read");
        assertThat(model().received().get(2).messages().getLast().content())
                .isEqualTo("ERROR: there is no tool named delete_order.");

        for (String bad : List.of("not json", "{\"order_id\":\"BW-3107\",\"amount\":1.234,\"why\":\"x\"}",
                "{\"order_id\":\"BW-3107\",\"amount\":10}")) {
            model().enqueueToolCall("refund_order", bad);
        }
        assertThat(finished(write(CLAIM, "act-all")).path("reply").asString()).endsWith("ERROR: why is missing.");
        assertThat(refunded()).isZero();

        model().enqueueToolCall("email_audience", "{\"performance_id\":\"GO-99\",\"text\":\"Hi\",\"why\":\"x\"}")
                .enqueueReply("Sorry");
        String elsewhere = write(CLAIM, "act-all");
        finished(elsewhere);
        assertThat(told()).isEqualTo("ERROR: there is no performance GO-99.");
        assertThat(ran(elsewhere)).isEmpty();
    }

    @Test
    void aRunEndsAtItsSixthTurnAtACutOffReplyAndAtAnOutage() {
        for (int i = 1; i <= 7; i++) {
            model().enqueueToolCall("add_note", NOTE.replace("Wants", "Wants " + i));
        }
        assertThat(finished(write(CLAIM, "by-risk")).path("calls").asInt()).isEqualTo(6);
        model().reset();

        model().enqueue(request -> {
            ModelResponse r = ScriptedModel.reply("We have refunded");
            return new ModelResponse(r.model(), r.content(), "", List.of(), FinishReason.LENGTH, r.usage(), 0, 0, 0);
        });
        JsonNode cutOff = finished(write(CLAIM, "by-risk"));
        assertThat(cutOff.path("status").asString()).isEqualTo("STOPPED");
        assertThat(cutOff.path("reply").asString()).isEqualTo("the reply was cut off at its limit");

        ModelException down = new ModelException(ModelException.Kind.RETRYABLE, "no answer", secret());
        model().enqueueFailure(down).enqueueFailure(down);
        String outage = write(CLAIM, "by-risk");
        assertThat(finished(outage).path("reply").asString()).isEqualTo("no answer");
        assertThat(run(outage).path("calls").asInt()).as("a call and one retry").isEqualTo(2);
        assertThat(history(outage)).doesNotContain("s3cret");
    }

    /** The original exception can name the model's URL, with a password in it. Temporal would keep it. */
    @Test
    void aTurnThatIsInterruptedIsFollowedByTheNextAndLeavesNoUrlInTheHistory() {
        model().enqueueFailure(new ModelException(ModelException.Kind.CANCELLED, "interrupted", secret()))
                .enqueueReply("Hello");
        String run = write(CLAIM, "by-risk");
        assertThat(finished(run).path("reply").asString()).isEqualTo("Hello");
        assertThat(history(run)).contains("CANCELLED", "interrupted").doesNotContain("s3cret", "ModelException");
    }

    /** A second try by Temporal would be a model call that no budget has seen. */
    @Test
    void aTurnThatBreaksIsNeverSentAgain() {
        model().respondWith(request -> {
            throw new IllegalStateException("a bug in an adapter");
        });
        assertThat(finished(write(CLAIM, "by-risk")).path("reply").asString()).isEqualTo("no reply after 6 turns");
        assertThat(model().received()).hasSize(6);
    }

    /** Nobody was asked about either, so it is the run's own memory that keeps this to one refund. */
    @Test
    void theSameSmallRefundTwiceInOneRunIsPaidOnce() {
        String small = WHOLE.replace("192", "20");
        model().enqueueToolCall("refund_order", small).enqueueToolCall("refund_order", small).enqueueReply("Goodbye");
        String run = write(CLAIM, "by-risk");
        finished(run);
        assertThat(ran(run)).containsExactly("1 the policy refunded £20.00 on BW-3107");
        assertThat(refunded()).isEqualTo(20_00);
    }

    /**
     * The till holds the order while the executor wants it. With the lock, the executor waits and then reads the order as
     * the till left it; without it, it would work on the order from before, and its change would overwrite the till's.
     */
    @Test
    void whileTheTillHoldsTheOrderTheExecutorWaitsForIt() throws Exception {
        model().enqueueToolCall("refund_order", WHOLE.replace("192", "20")).enqueueReply("Goodbye");
        String run;
        try (Connection till = dataSource.getConnection()) {
            till.setAutoCommit(false);
            till.createStatement().executeUpdate("update orders set refunded_pence = refunded_pence + 500, "
                    + "row_version = row_version + 1 where id = 'BW-3107'");
            run = write(CLAIM, "act-all");
            await().atMost(Duration.ofSeconds(30)).until(() -> jdbc.sql("select count(*) from pg_stat_activity "
                    + "where wait_event_type = 'Lock' and query like '%orders%'").query(Integer.class).single() > 0);
            till.commit();
        }
        finished(run);
        assertThat(ran(run)).containsExactly("2 the policy refunded £20.00 on BW-3107");
        assertThat(refunded()).as("£5 at the till and £20 by the desk").isEqualTo(25_00);
    }

    /** The record of a refund and the money are one change: if the order can't be written, nothing was recorded. */
    @Test
    void aRefundThatFailsHalfwayLeavesNoTraceAndRunsAgain() {
        executor.beforeNext(() -> {
            jdbc.sql("alter table orders add constraint till_closed check (refunded_pence = 0) not valid").update();
            executor.beforeNext(this::openTill); // before the second try
        });
        model().enqueueToolCall("refund_order", WHOLE.replace("192", "20")).enqueueReply("Goodbye");
        try {
            String run = write(CLAIM, "by-risk");
            finished(run);
            assertThat(ran(run)).containsExactly("1 the policy refunded £20.00 on BW-3107");
            assertThat(refunded()).isEqualTo(20_00);
        } finally {
            openTill();
        }
    }

    private void openTill() {
        jdbc.sql("alter table orders drop constraint if exists till_closed").update();
    }

    /** A step whose answer got lost runs again. If writing the same row twice failed, it would fail for ever. */
    @Test
    void recordingTheSameThingTwiceChangesNothing() {
        model().enqueueToolCall("add_note", NOTE).enqueueReply("Goodbye");
        String run = write(CLAIM, "by-risk");
        finished(run);
        JsonNode before = run(run);
        Proposal note = records.proposal(run + "-1", 1).orElseThrow().proposal();

        records.propose(note, 1L);
        records.decide(new Decision(note.id(), 1, Decision.Kind.REJECT, new Person("ben", Role.DUTY), "Late", null));

        assertThat(run(run)).isEqualTo(before);
    }

    /** The cap counts proposals, not versions: a change to the third one is still heard to the end. */
    @Test
    void theLastProposalThatMayAskCanStillBeChanged() {
        for (int pounds : new int[] {60, 70, 80}) {
            model().enqueueToolCall("refund_order", WHOLE.replace("192", "" + pounds));
        }
        model().enqueueReply("Goodbye");
        String run = write(CLAIM, "by-risk");
        decide("ben", card(run, "Refund £60", 1), reject("No."));
        decide("ben", card(run, "Refund £70", 1), reject("No."));
        decide("ben", card(run, "Refund £80", 1), editAmount("160", "She rang."));
        assertThat(decide("ana", card(run, "Refund £160", 2), approve()).status()).isEqualTo(200);
        finished(run);
        assertThat(refunded()).isEqualTo(160_00);
    }

    @Test
    void aTextCanBeChangedToo() {
        model().enqueueToolCall("email_audience", "{\"performance_id\":\"GO-16A\",\"text\":\"Swap?\",\"why\":\"x\"}")
                .enqueueReply("Goodbye");
        String run = write(CLAIM, "by-risk");
        decide("ana", card(run, "Email", 1), Map.of("decision", "EDIT", "changes", Map.of("text", "Doors open at 14:00.")));
        finished(run);
        assertThat(told()).isEqualTo("CHANGED by staff: the email was sent, with a text that staff changed.");
    }

    /** The rule is about this kind of action, and it asks people about what may be done, never about what may not. */
    @Test
    void afterANoTheImpossibleStaysImpossibleAndANoteIsStillJustANote() {
        model().enqueueToolCall("refund_order", WHOLE).enqueueToolCall("refund_order", WHOLE.replace("192", "193"))
                .enqueueToolCall("add_note", NOTE).enqueueReply("Goodbye");
        String run = write(CLAIM, "by-risk");
        decide("ana", card(run, "Refund £192.00", 1), reject("No."));
        finished(run);
        assertThat(model().received().get(2).messages().getLast().content())
                .isEqualTo("NOT DONE: this isn't allowed: more would be refunded than the customer paid.");
        assertThat(ran(run)).containsExactly("1 the policy the note is on the order");
    }

    /** No to a person's version is the answer to that version: the agent asking for it again gets it again. */
    @Test
    void aNoToAnEditAnswersTheSameProposalAgain() {
        model().enqueueToolCall("refund_order", WHOLE).enqueueToolCall("refund_order", WHOLE.replace("192", "160"))
                .enqueueReply("Goodbye");
        String run = write(CLAIM, "by-risk");
        decide("ben", card(run, "Refund £192.00", 1), editAmount("160", "Her mother."));
        decide("ana", card(run, "Refund £160.00", 2), reject("Two seats, no more."));
        finished(run);
        assertThat(told()).isEqualTo("NOT DONE: staff said no. Staff say: \"Two seats, no more.\"");
        assertThat(run(run).path("proposals").size()).as("no second card").isEqualTo(2);
    }

    /**
     * The order's own records can refuse a yes that should never have been possible, say if a NEVER had become a card. That
     * refusal is final: it ends with a no instead of a step that is retried for ever, and it leaves nothing behind.
     */
    @Test
    void aRefundTheOrdersRecordsCanNeverTakeIsANo() {
        String runId = "impossible-" + System.nanoTime();
        records.start(runId, "BW-3107", CLAIM, Mode.BY_RISK);
        Order order = jdbc.sql("select id, customer, seats, performance_id, paid_pence, refunded_pence, row_version "
                + "from orders where id = 'BW-3107'").query(Order.class).single();
        Map<String, String> params = Map.of("order_id", "BW-3107", "amount", "192.01");
        Proposal impossible = new Proposal(runId, runId + "-1", 1, "refund_order", params,
                TheatreActions.find("refund_order").orElseThrow().facts().apply(params, order),
                new Verdict(Level.ASK_DUTY, "a break"), "x", Person.AGENT, null);
        records.propose(impossible, 1L);
        records.decide(new Decision(impossible.id(), 1, Decision.Kind.APPROVE, new Person("ben", Role.DUTY), null, null));

        assertThat(executor.execute(impossible.id(), 1).refused()).isEqualTo("the order's records refused it");
        assertThat(refunded()).isZero();
        assertThat(jdbc.sql("select count(*) from executions where proposal_id = :id").param("id", impossible.id())
                .query(Integer.class).single()).isZero();
    }

    @Test
    void whatIsNeverAllowedIsStoppedByThePolicyInEveryMode() {
        model().enqueueToolCall("refund_order", WHOLE.replace("192", "192.01")).enqueueReply("Sorry");
        String run = write(CLAIM, "act-all");
        finished(run);
        assertThat(told()).isEqualTo("NOT DONE: this isn't allowed: more would be refunded than the customer paid.");
        assertThat(ran(run)).isEmpty();
        assertThat(refunded()).isZero();
    }

    @Test
    void anOrderThatKeepsChangingEndsTheProposalAtItsFifthVersion() {
        model().enqueueToolCall("refund_order", WHOLE.replace("192", "64")).enqueueReply("Sorry");
        String run = write(CLAIM, "by-risk");
        for (int version = 1; version <= 5; version++) {
            JsonNode card = card(run, "Refund £64.00", version);
            if (version == 5) {
                Answer edit = decide("ben", card, editAmount("32", "One seat"));
                assertThat(edit.status()).isEqualTo(409);
                assertThat(edit.detail()).isEqualTo("changed too often: approve or reject");
            }
            jdbc.sql("update orders set row_version = row_version + 1").update();
            assertThat(decide("ben", card, approve()).status()).isEqualTo(200);
        }
        finished(run);
        assertThat(told()).startsWith("NOT DONE: the order kept changing");
        assertThat(refunded()).isZero();
    }

    /** Ben's own small edit is his decision, not the policy's, and his reason reaches the agent. */
    @Test
    void aSmallEditIsStillItsEditorsDecision() {
        model().enqueueToolCall("refund_order", WHOLE).enqueueReply("Goodbye");
        String run = write(CLAIM, "by-risk");
        decide("ben", card(run, "Refund £192.00", 1), editAmount("20", "A gesture."));
        finished(run);
        assertThat(ran(run)).containsExactly("2 ben refunded £20.00 on BW-3107");
        assertThat(told()).endsWith("Staff say: \"A gesture.\"");
    }

    /** Ben's change was a yes to the order as he saw it. It isn't one to the order as it is now. */
    @Test
    void anEditIsAskedAgainWhenTheOrderChangesBeforeItRuns() {
        model().enqueueToolCall("refund_order", WHOLE).enqueueReply("Goodbye");
        executor.beforeNext(() -> jdbc.sql("update orders set refunded_pence = 500, row_version = row_version + 1 "
                + "where id = 'BW-3107'").update());
        String run = write(CLAIM, "by-risk");
        decide("ben", card(run, "Refund £192.00", 1), editAmount("20", "A gesture."));

        // £25 in all would run unasked, but a person has been asked about this refund
        JsonNode again = card(run, "Refund £20.00", 3);
        assertThat(again.path("text").asString()).contains("£25.00 refunded", "the order has changed", "A gesture.");
        assertThat(refunded()).isEqualTo(5_00);

        decide("ben", again, approve());
        finished(run);
        assertThat(ran(run)).containsExactly("3 ben refunded £20.00 on BW-3107");
        assertThat(refunded()).isEqualTo(25_00);
        assertThat(told()).isEqualTo("CHANGED by staff: refunded £20.00 on BW-3107, not £192.00. Staff say: \"A gesture.\"");
    }

    @Test
    void requestsThatMakeNoSenseAreRefused() {
        for (Map<String, Object> bad : List.<Map<String, Object>>of(Map.of("orderId", "BW-1", "message", "Hi"),
                Map.of("orderId", "BW-3107", "message", " "), Map.of("orderId", "BW-3107", "message", "x".repeat(2001)),
                Map.of("orderId", "BW-3107", "message", "Hi", "policy", "yolo"),
                Map.of("orderId", "BW-3107", "message", "Hi", "expirySeconds", 0))) {
            assertThat(send(post("/messages").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(bad))).status()).as("%s", bad).isEqualTo(400);
        }
        assertThat(send(get("/cards")).status()).isEqualTo(401);
        assertThat(send(get("/cards").header("Authorization", "Bearer ")).status()).isEqualTo(401);
        assertThat(decide("ana", "none-1", 1, approve()).status()).isEqualTo(404);

        model().enqueueToolCall("refund_order", WHOLE).enqueueReply("Goodbye");
        String run = write(Map.of("orderId", "BW-3107", "message", CLAIM, "expirySeconds", 999_999_999));
        JsonNode card = card(run, "Refund", 1);
        assertThat(jdbc.sql("select extract(epoch from expires_at - created_at) from proposal_versions "
                + "where run_id = :run").param("run", run).query(Double.class).single())
                .as("a request can't keep a card open for longer than 8 hours").isLessThanOrEqualTo(8 * 3600 + 5.0);
        assertThat(decide("ana", card, Map.of("decision", "EXPIRE")).status()).isEqualTo(400);
        assertThat(decide("ana", card, Map.of("decision", "APPROVE", "changes", Map.of("amount", "64"))).status())
                .as("a yes with another amount is neither a yes nor an edit").isEqualTo(400);
        assertThat(refunded()).isZero();
        assertThat(decide("ana", card, Map.of("decision", "EDIT", "changes", Collections.singletonMap("amount", null)))
                .status()).isEqualTo(400);
        for (Map<String, String> changes : List.<Map<String, String>>of(Map.of(), Map.of("amount", "lots"),
                Map.of("amount", "1e999999999"), Map.of("amount", "-64"))) {
            assertThat(decide("ana", card, Map.of("decision", "EDIT", "changes", changes)).status()).as("%s", changes)
                    .isEqualTo(422);
        }
        decide("ana", card, reject("No."));
        finished(run);
    }

    private String history(String runId) {
        return temporal.fetchHistory(runId).toJson(true);
    }

    private static RuntimeException secret() {
        return new IllegalStateException("http://maya:s3cret@ollama refused");
    }
}
