package com.agenticsystemdesign.evals.review;

import com.agenticsystemdesign.evals.Conflict;
import com.agenticsystemdesign.evals.evalset.CaseStore;
import com.agenticsystemdesign.evals.evalset.Category;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.evalset.Expected;
import com.agenticsystemdesign.evals.evalset.Provenance;
import com.agenticsystemdesign.evals.evalset.Split;
import com.agenticsystemdesign.evals.evalset.StoredCase;
import com.agenticsystemdesign.evals.online.Conversation;
import com.agenticsystemdesign.evals.online.Conversations;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * A confirmed production failure goes back into the offline eval set, so the next version is tested on it.
 * Guarantees: only with a reviewer and the reviewer's expected outcome (a case without either is refused, and the
 * eval set refuses it again); in the world the agent saw ({@link FixtureFromConversation}); into TUNING, because a
 * person has read it; and the case and the review item's link to it commit together or not at all.
 */
@Component
public class Promotion {

    private final CaseStore cases;
    private final Conversations conversations;
    private final JdbcClient jdbc;
    private final TransactionOperations tx;

    public Promotion(CaseStore cases, Conversations conversations, JdbcClient jdbc, TransactionOperations tx) {
        this.cases = cases;
        this.conversations = conversations;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    /**
     * @param category null for {@link FixtureFromConversation}'s default
     * @throws IllegalArgumentException without a reviewer or an expected outcome
     * @throws java.util.NoSuchElementException if there is no such item
     * @throws Conflict                 if the item was already reviewed
     */
    public StoredCase confirmFailure(long itemId, String reviewer, String note, Expected expected,
                                     Category category) {
        requireReviewer(reviewer);
        if (expected == null || expected.action() == null) {
            throw new IllegalArgumentException("a confirmed failure needs the expected outcome (at least its action)");
        }
        return tx.execute(status -> {
            String conversationId = jdbc.sql(
                            "select conversation_id from review_items where id = ? and status = 'OPEN' for update")
                    .param(itemId).query(String.class).optional().orElse(null);
            if (conversationId == null) {
                ReviewQueue.requireOpen(jdbc, itemId); // throws: there is no such item, or it was reviewed
                throw new Conflict("review item " + itemId + " is not open");
            }
            Conversation c = conversations.find(conversationId).orElseThrow();
            EvalCase evalCase = FixtureFromConversation.evalCase(c, expected, category);
            StoredCase stored = cases.admit(evalCase, new Provenance("production:" + conversationId, "production",
                    reviewer, Instant.now(), note), Split.TUNING);
            jdbc.sql("""
                            update review_items set status = 'CONFIRMED_FAILURE', reviewer = ?, note = ?,
                                                    case_id = ?, reviewed_at = now()
                            where id = ?""")
                    .params(reviewer, note, stored.caseId(), itemId).update();
            return stored;
        });
    }

    static void requireReviewer(String reviewer) {
        if (reviewer == null || reviewer.isBlank()) {
            throw new IllegalArgumentException("a review needs a reviewer");
        }
    }
}
