package com.agenticsystemdesign.rag.retrieve;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

/** Component 6: who may read what is decided at question time, from the directory, inside the search. */
class PermissionsTest extends IndexedCorpusTest {

    static final String QUESTION = "Is it safe to skip the drain when rolling back the ledger?";

    @Test
    void someoneWhoLeftOnCallCannotRetrieveTheRunbookAndTheIndexIsUntouched() {
        // The runbook is restricted to ledger-oncall; Sam is on it.
        assertThat(promptDocs(search("sam", QUESTION, defaults()))).contains("ledger-rollback");

        long chunks = index.chunkCount();
        long maxChunkId = index.maxChunkId();
        directory.setGroups("sam", Set.of("engineering")); // Sam left on-call

        ContextSet after = search("sam", QUESTION, defaults());
        assertThat(rankOf("ledger-rollback", after.ranked())).isZero(); // filtered before ranking, not after
        assertThat(after.passages()).isNotEmpty();
        assertThat(index.chunkCount()).isEqualTo(chunks);
        assertThat(index.maxChunkId()).isEqualTo(maxChunkId);

        // Lee was never on it: not one chunk of the runbook, in any list.
        assertThat(rankOf("ledger-rollback", search("lee", QUESTION, defaults()).ranked())).isZero();

        // A retired document is gone for everyone, Ana (in every group) included.
        index.retire("ledger-rollback-legacy");
        assertThat(rankOf("ledger-rollback-legacy", search("ana", QUESTION, defaults()).ranked())).isZero();
    }
}
