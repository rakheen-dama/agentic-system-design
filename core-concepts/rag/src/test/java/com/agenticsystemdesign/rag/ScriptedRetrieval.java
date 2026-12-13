package com.agenticsystemdesign.rag;

import com.agenticsystemdesign.rag.access.AccessScope;
import com.agenticsystemdesign.rag.retrieve.ContextSet;
import com.agenticsystemdesign.rag.retrieve.Passage;
import com.agenticsystemdesign.rag.retrieve.PreparedQuery;
import com.agenticsystemdesign.rag.retrieve.QueryPreparer;
import com.agenticsystemdesign.rag.retrieve.Retrieval;
import com.agenticsystemdesign.rag.retrieve.SearchOptions;
import com.agenticsystemdesign.rag.retrieve.Turn;
import com.agenticsystemdesign.rag.trace.Stages;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Stands in for the retrieval pipeline when a test is about what happens <em>after</em> retrieval (the answer, the
 * investigator): a query preparer that searches the question as asked, and a retrieval that returns the passages
 * a test chose, recording the scope and query of every call.
 */
@TestConfiguration(proxyBeanMethods = false)
public class ScriptedRetrieval {

    @Bean
    @Primary
    FixedRetrieval fixedRetrieval() {
        return new FixedRetrieval();
    }

    @Bean
    @Primary
    VerbatimPreparer verbatimPreparer() {
        return new VerbatimPreparer();
    }

    public static class FixedRetrieval implements Retrieval {

        public record Call(AccessScope scope, String searchText) { }

        private final List<Call> calls = new CopyOnWriteArrayList<>();
        private volatile Function<String, ContextSet> responder = q -> ContextSet.empty(3500);

        @Override
        public ContextSet retrieve(AccessScope scope, PreparedQuery query, SearchOptions options, Stages stages) {
            calls.add(new Call(scope, query.searchText()));
            return responder.apply(query.searchText());
        }

        public void respondWith(Function<String, ContextSet> r) {
            responder = r;
        }

        public List<Call> calls() {
            return List.copyOf(calls);
        }

        public void reset() {
            calls.clear();
            responder = q -> ContextSet.empty(3500);
        }
    }

    public static class VerbatimPreparer implements QueryPreparer {

        private final List<List<Turn>> histories = new CopyOnWriteArrayList<>();

        @Override
        public PreparedQuery prepare(String runId, String question, List<Turn> history, SearchOptions options,
                                     Stages stages) {
            histories.add(List.copyOf(history));
            return new PreparedQuery(question, question, false, null);
        }

        /** The history each call was given, oldest call first. */
        public List<List<Turn>> histories() {
            return List.copyOf(histories);
        }
    }

    /** A context set of these passages, labelled S1, S2... in order, as the context selector would. */
    public static ContextSet contextOf(Passage... passages) {
        List<Passage> labelled = new java.util.ArrayList<>();
        int tokens = 0;
        for (int i = 0; i < passages.length; i++) {
            Passage p = passages[i];
            labelled.add(new Passage("S" + (i + 1), p.docId(), p.revision(), p.buildId(), p.parentOrdinal(),
                    p.title(), p.heading(), p.text(), p.tokens(), p.matchedChunkIds()));
            tokens += p.tokens();
        }
        return new ContextSet(labelled, tokens, 3500, List.of(), List.of());
    }

    public static Passage passage(String docId, long revision, String title, String heading, String text) {
        return new Passage("", docId, revision, 100 + revision, 0, title, heading, text, text.length() / 4,
                List.of(1L));
    }

    // Sections of the corpus docs (src/main/resources/corpus), word for word, as the index would hand them back.

    public static final Passage WHAT_MOVES_AN_INVOICE_TO_PAID = passage("invoice-status", 3,
            "How invoice status changes", "What moves an invoice to paid",
            "An invoice moves from `pending` to `paid` only when the billing service receives a `payment.confirmed` "
                    + "event from the payments service for that invoice. The billing service never asks the card "
                    + "processor directly and never polls the payments service. The event carries the invoice id, "
                    + "the amount and the charge id; billing checks the amount, marks the invoice `paid` and posts "
                    + "the entry to the ledger.");

    public static final Passage A_CHARGE_IS_NOT_A_PAYMENT = passage("invoice-status", 3,
            "How invoice status changes", "A charge is not a payment",
            "A successful card charge alone does not change the invoice. The payments service records the charge "
                    + "first and sends the `payment.confirmed` event afterwards, as a separate step. If that event "
                    + "is delayed or never arrives, the customer has been charged but the invoice stays `pending`, "
                    + "and the merchant's dashboard shows it as unpaid.");

    public static final Passage THE_DEAD_LETTER_QUEUE = passage("payment-events", 2, "Payment event delivery",
            "The dead-letter queue", "After the fifth failed attempt the event is parked in the dead-letter queue "
                    + "`payments.dlq` and no further attempts are made. A parked event stays there until someone "
                    + "replays it; it does not expire.");
}
