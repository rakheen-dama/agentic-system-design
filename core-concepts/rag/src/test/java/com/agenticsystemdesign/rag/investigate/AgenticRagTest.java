package com.agenticsystemdesign.rag.investigate;

import static com.agenticsystemdesign.rag.ScriptedRetrieval.A_CHARGE_IS_NOT_A_PAYMENT;
import static com.agenticsystemdesign.rag.ScriptedRetrieval.THE_DEAD_LETTER_QUEUE;
import static com.agenticsystemdesign.rag.ScriptedRetrieval.WHAT_MOVES_AN_INVOICE_TO_PAID;
import static com.agenticsystemdesign.rag.ScriptedRetrieval.contextOf;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.rag.RagProperties;
import com.agenticsystemdesign.rag.RagTest;
import com.agenticsystemdesign.rag.ScriptedRetrieval;
import com.agenticsystemdesign.rag.ScriptedRetrieval.FixedRetrieval;
import com.agenticsystemdesign.rag.access.Directory;
import com.agenticsystemdesign.rag.answer.Answer.Citation;
import com.agenticsystemdesign.rag.gateway.ModelAdapter;
import com.agenticsystemdesign.rag.gateway.ModelException;
import com.agenticsystemdesign.rag.gateway.ModelRequest;
import com.agenticsystemdesign.rag.gateway.ScriptedModel;
import com.agenticsystemdesign.rag.investigate.Investigation.Outcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/**
 * Component 12: the answer to "why is it still pending?" isn't in any one document. The investigator follows the
 * dependency (invoice status → payment events → this invoice's deliveries) with the asker's permissions, checked
 * again on every call, and stops at its caps.
 */
@RagTest
@Import(ScriptedRetrieval.class)
class AgenticRagTest {

    static final String QUESTION = "Why is invoice INV-88412 still pending? The customer was charged.";
    static final String ANSWER = "Billing marks an invoice paid only when the payment.confirmed event arrives [S1]. "
            + "For INV-88412 all 5 delivery attempts failed with a 503 and the event was parked in the dead-letter "
            + "queue [S3][D1], so the invoice stays pending until payments on-call replays it.";

    @Autowired
    Investigator investigator;

    @Autowired
    FixedRetrieval retrieval;

    @Autowired
    ModelAdapter adapter;

    @Autowired
    Directory directory;

    @Autowired
    LiveDataLoader liveData;

    @Autowired
    RagProperties props;

    ScriptedModel model;

    @BeforeEach
    void setUp() {
        model = (ScriptedModel) adapter;
        model.reset();
        retrieval.reset();
        liveData.load();
        directory.putUser("ana", "Ana", Set.of("engineering", "ledger-oncall", "payments-oncall"));
        directory.putUser("lee", "Lee", Set.of("engineering"));
        retrieval.respondWith(q -> q.contains("event") ? contextOf(THE_DEAD_LETTER_QUEUE)
                : contextOf(WHAT_MOVES_AN_INVOICE_TO_PAID, A_CHARGE_IS_NOT_A_PAYMENT));
    }

    @Test
    void theInvestigatorFollowsTheDependencyWithTheAskersPermissionsAndStopsAtItsCaps() {
        // Ana (payments on-call). While the run is under way the directory changes: she joins sre.
        scriptTheInvestigation(() -> directory.setGroups("ana",
                Set.of("engineering", "ledger-oncall", "payments-oncall", "sre")));
        List<InvestigationEvent> streamed = new ArrayList<>();
        Investigation ana = investigator.investigate("ana", QUESTION, streamed::add);

        assertThat(ana.outcome()).isEqualTo(Outcome.ANSWERED);
        assertThat(streamed).isEqualTo(ana.events()).extracting(InvestigationEvent::type).containsExactly(
                "step", "tool-call", "tool-result",
                "step", "tool-call", "tool-result",
                "step", "tool-call", "tool-result",
                "step", "answer");
        assertThat(streamed).extracting(InvestigationEvent::text)
                .contains("Checking payment delivery for INV-88412…", "INV-88412: dead_lettered after 5 attempt(s)");
        // Labels are unique across the run: the second search's S1 became S3; the live result is D1.
        assertThat(streamed).extracting(InvestigationEvent::label).containsSubsequence("S1, S2", "S3", "D1");
        assertThat(ana.answer().citations()).extracting(Citation::label).containsExactly("S1", "S3", "D1");
        assertThat(ana.answer().citations().getLast().docId()).isEqualTo("live:payments/INV-88412");
        assertThat(ana.answer().droppedLabels()).isEmpty();
        assertThat(model.lastRequest().messages().getLast().content())
                .contains("<data label=\"D1\"", "state: dead_lettered", "503 from billing-webhooks");
        // Every search ran with Ana's scope as the directory had it at that moment, not at the start.
        assertThat(retrieval.calls()).hasSize(2);
        assertThat(retrieval.calls().get(0).scope().groups()).doesNotContain("sre");
        assertThat(retrieval.calls().get(1).scope().groups()).contains("sre");
        assertThat(retrieval.calls()).allSatisfy(c -> assertThat(c.scope().userId()).isEqualTo("ana"));

        // Lee (engineering only), the same script: the delivery tool refuses, and the data never reaches the model.
        model.reset();
        scriptTheInvestigation(() -> { });
        Investigation lee = investigator.investigate("lee", QUESTION, InvestigationListener.NONE);

        assertThat(lee.events()).filteredOn(e -> e.type().equals("refused")).singleElement()
                .satisfies(e -> assertThat(e.text()).contains("needs the payments-oncall group"));
        assertThat(model.received()).allSatisfy(r -> assertThat(r.messages()).noneSatisfy(
                m -> assertThat(m.content()).contains("dead_lettered")));
        // The model cited a D1 the run never produced for Lee: dropped, not shown.
        assertThat(lee.answer().droppedLabels()).containsExactly("D1");
        assertThat(lee.answer().citations()).extracting(Citation::label).containsExactly("S1", "S3");

        // A model that never stops calling tools stops at the step cap, with no model call past it.
        model.reset();
        model.respondWith(r -> ScriptedModel.toolCalls(model.call("search_docs", "{\"query\":\"invoice\"}")));
        Investigation runaway = investigator.investigate("ana", QUESTION, InvestigationListener.NONE);

        assertThat(runaway.outcome()).isEqualTo(Outcome.STEP_LIMIT);
        assertThat(model.received()).hasSize(props.investigate().maxSteps());
        assertThat(runaway.events()).extracting(InvestigationEvent::type).endsWith("cap", "answer");
        assertThat(runaway.answer().text()).startsWith("I stopped before reaching an answer. What I found so far: [S1]");

        // Garbled calls count toward the repair limit, including the one Ollama couldn't even parse (its HTTP 500).
        model.reset();
        model.enqueueFailure(ModelException.malformedToolCall(
                "XML syntax error on line 3: element <function> closed by </parameter>"));
        model.enqueueToolCall("search_docs", "{\"query\": \"invoice");
        model.enqueueToolCall("search_docs", "{\"query\":\"invoice\",\"user\":\"lee\"}"); // no tool takes a user
        Investigation garbled = investigator.investigate("ana", QUESTION, InvestigationListener.NONE);

        assertThat(garbled.outcome()).isEqualTo(Outcome.REPAIR_LIMIT);
        assertThat(model.received()).hasSize(props.investigate().repairLimit());
        assertThat(model.received().get(1).messages().getLast().content()).contains("could not be parsed");
        assertThat(garbled.events()).filteredOn(e -> e.type().equals("refused")).extracting(InvestigationEvent::text)
                .satisfiesExactly(
                        t -> assertThat(t).contains("couldn't be parsed"),
                        t -> assertThat(t).contains("not valid JSON"),
                        t -> assertThat(t).contains("unknown argument 'user'"));
    }

    /** search invoice status → search payment events → this invoice's deliveries → answer citing S1, S3 and D1. */
    private void scriptTheInvestigation(Runnable betweenTheSearches) {
        model.enqueueToolCall("search_docs", "{\"query\":\"invoice status pending paid\"}");
        model.enqueue((ModelRequest r) -> {
            betweenTheSearches.run();
            return ScriptedModel.toolCalls(model.call("search_docs", "{\"query\":\"payment event delivery\"}"));
        });
        model.enqueueToolCall("get_payment_delivery", "{\"invoice_id\":\"INV-88412\"}");
        model.enqueueReply(ANSWER);
    }
}
