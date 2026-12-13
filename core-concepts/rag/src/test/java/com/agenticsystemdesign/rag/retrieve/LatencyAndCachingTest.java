package com.agenticsystemdesign.rag.retrieve;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.rag.trace.Stages;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The caches of component 13: each is keyed by what makes it true, so neither can serve a wrong answer. */
class LatencyAndCachingTest extends IndexedCorpusTest {

    @Test
    void aCachedQueryVectorNeverReusesResultsAndACachedPassageIsNeverStale() {
        String question = "What should I check before rolling back the ledger service?";
        Stages first = new Stages();
        ContextSet before = search("sam", question, List.of(), defaults(), first);
        assertThat(stage(first, "embed").detail()).containsEntry("cached", false);
        assertThat(promptDocs(before)).contains("ledger-rollback");
        long oldBuild = index.liveBuild("ledger-rollback");

        // Same question, but Sam has left on-call in between: the vector is reused, the search is not.
        directory.setGroups("sam", Set.of("engineering"));
        Stages second = new Stages();
        ContextSet afterRevoke = search("sam", question, List.of(), defaults(), second);
        assertThat(stage(second, "embed").detail()).containsEntry("cached", true);
        assertThat(promptDocs(afterRevoke)).doesNotContain("ledger-rollback");
        assertThat((Integer) stage(second, "parents").detail().get("cached")).isPositive();

        // Back on-call, and the runbook gets edited: a new build, so new parent keys. The old build's cached
        // parent is never asked for again; the passage is the new text.
        directory.setGroups("sam", Set.of("engineering", "ledger-oncall"));
        String added = "Since PM-2291, shipctl refuses --skip-drain while a migration is pending.";
        long newBuild = index.publish("ledger-rollback", body -> body.replace("## Exceptions\n",
                "## Exceptions\n\n" + added + "\n"));
        Stages third = new Stages();
        ContextSet afterEdit = search("sam", question, List.of(), defaults(), third);

        Passage runbook = afterEdit.passages().stream().filter(p -> p.docId().equals("ledger-rollback"))
                .findFirst().orElseThrow();
        assertThat(newBuild).isNotEqualTo(oldBuild);
        assertThat(runbook.buildId()).isEqualTo(newBuild);
        assertThat(runbook.text()).contains(added);
        assertThat(stage(third, "embed").detail()).containsEntry("cached", true);
        assertThat((Integer) stage(third, "parents").detail().get("fetched")).isPositive();
    }
}
