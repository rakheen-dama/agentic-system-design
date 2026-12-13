package com.agenticsystemdesign.rag.retrieve;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.rag.gateway.ModelRequest;
import com.agenticsystemdesign.rag.trace.Stages;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Components 7 and 8: how a question becomes a search, and why one kind of search isn't enough. */
class SearchingDocumentsTest extends IndexedCorpusTest {

    /**
     * Measured 2026-12-13 (bge-small-en-v1.5, whole corpus, one chunk per section, default enrichment): for the
     * plain-words question the runbook's best chunk ranks 16th by BM25 and 8th by vectors, because the runbook
     * says "roll back" and "failed health checks", never "revert" or "broken". For the error code, BM25 puts the
     * error reference first. Hybrid keeps both in the prompt.
     */
    @Test
    void hybridSearchFindsBothThePlainWordsQuestionAndTheExactErrorCode() {
        String plainWords = "How do I revert a broken ledger release?";
        ContextSet keywordOnly = search("ana", plainWords, defaults().withSearches(true, false));
        ContextSet vectorOnly = search("ana", plainWords, defaults().withSearches(false, true));
        ContextSet hybrid = search("ana", plainWords, defaults().withRerank(false));

        assertThat(rankOf("ledger-rollback", keywordOnly.ranked()))
                .isGreaterThan(rankOf("ledger-rollback", vectorOnly.ranked()));
        assertThat(promptDocs(keywordOnly)).doesNotContain("ledger-rollback");
        assertThat(promptDocs(vectorOnly)).contains("ledger-rollback");
        assertThat(promptDocs(hybrid)).contains("ledger-rollback");

        String errorCode = "What does ERR_LEDGER_LOCK mean?";
        ContextSet keywordForCode = search("ana", errorCode, defaults().withSearches(true, false));
        ContextSet hybridForCode = search("ana", errorCode, defaults().withRerank(false));

        assertThat(keywordForCode.ranked().getFirst().docId()).isEqualTo("err-ledger-lock");
        assertThat(promptDocs(hybridForCode).getFirst()).isEqualTo("err-ledger-lock");
        // Fusion keeps where each list ranked a chunk: the error reference was found by both searches.
        Candidate top = hybridForCode.ranked().getFirst();
        assertThat(top.keywordRank()).isNotNull();
        assertThat(top.vectorRank()).isNotNull();
        assertThat(top.fusedScore()).isEqualTo(1.0 / (60 + top.keywordRank()) + 1.0 / (60 + top.vectorRank()));
    }

    @Test
    void aFollowUpIsRewrittenIntoAStandaloneSearchAndTheQuestionIsKept() {
        List<Turn> history = List.of(
                new Turn(Turn.Role.USER, "The 14:00 ledger deploy failed its health checks."),
                new Turn(Turn.Role.ASSISTANT, "Is a schema migration running? Check the deploy log first."));
        String followUp = "No migration. How do I undo it?";

        model.enqueueReply("{\"query\": \"How do I roll back a failed ledger deploy?\"}");
        SearchOptions options = defaults().withRerank(false);
        Stages stages = new Stages();
        PreparedQuery query = preparer.prepare("test-run", followUp, history, options, stages);
        ContextSet context = retrieval.retrieve(directory.scopeFor("sam"), query, options, stages);

        assertThat(query.searchText()).isEqualTo("How do I roll back a failed ledger deploy?");
        assertThat(query.rewritten()).isTrue();
        assertThat(query.question()).isEqualTo(followUp);
        assertThat(stage(stages, "rewrite").detail()).containsEntry("searchText", query.searchText());
        assertThat(promptDocs(context)).contains("ledger-rollback");
        // Searched as asked, "it" points nowhere: the runbook's best chunk ranked 11th, against 3rd (2026-12-13).
        ContextSet asAsked = search("sam", followUp, options.withRewrite(false));
        assertThat(rankOf("ledger-rollback", context.ranked())).isLessThan(rankOf("ledger-rollback", asAsked.ranked()));
        // One small, cheap call: no thinking, temperature 0, a short structured reply.
        ModelRequest call = model.received().getFirst();
        assertThat(call.think()).isFalse();
        assertThat(call.temperature()).isZero();
        assertThat(call.maxOutputTokens()).isLessThanOrEqualTo(80);
        assertThat(call.responseSchema()).isNotNull();

        // A first question has nothing to resolve: no model call.
        model.reset();
        PreparedQuery first = preparer.prepare("test-run", "How do I roll back the ledger?", List.of(), defaults(),
                new Stages());
        assertThat(first.rewritten()).isFalse();
        assertThat(first.searchText()).isEqualTo("How do I roll back the ledger?");
        assertThat(model.received()).isEmpty();

        // A malformed rewrite is not searched: the last user turn carries the referent instead.
        model.enqueueReply("Sure! You want the ledger rollback runbook.");
        Stages fallbackStages = new Stages();
        PreparedQuery fallback = preparer.prepare("test-run", followUp, history, defaults(), fallbackStages);
        assertThat(fallback.searchText())
                .isEqualTo("The 14:00 ledger deploy failed its health checks. No migration. How do I undo it?");
        assertThat(fallback.question()).isEqualTo(followUp);
        assertThat(stage(fallbackStages, "rewrite").detail()).containsKey("fallback");
    }
}
