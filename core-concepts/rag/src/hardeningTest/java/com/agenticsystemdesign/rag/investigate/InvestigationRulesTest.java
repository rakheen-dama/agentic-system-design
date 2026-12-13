package com.agenticsystemdesign.rag.investigate;

import static com.agenticsystemdesign.rag.ScriptedRetrieval.WHAT_MOVES_AN_INVOICE_TO_PAID;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.rag.investigate.Investigation.Outcome;
import com.agenticsystemdesign.rag.investigate.InvestigationCaps.Stop;
import com.agenticsystemdesign.rag.tokens.TokenEstimator;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** The investigator's pure rules: caps that core tests don't reach, the result cap, and investigation labels. */
class InvestigationRulesTest {

    @Test
    void theTimeLimitStopsTheNextToolCallAndTheRepairLimitComesBeforeTheStepLimit() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-13T10:00:00Z"));
        InvestigationCaps caps = new InvestigationCaps(8, 3, Duration.ofSeconds(180), now::get);

        assertThat(caps.beforeToolCall()).isEmpty();
        now.set(now.get().plusSeconds(180));
        assertThat(caps.beforeToolCall()).map(Stop::outcome).contains(Outcome.TIME_LIMIT);

        InvestigationCaps fresh = new InvestigationCaps(8, 3, Duration.ofSeconds(180), now::get);
        assertThat(fresh.beforeModelCall(8, 3)).map(Stop::outcome).contains(Outcome.REPAIR_LIMIT);
        assertThat(fresh.beforeModelCall(8, 2)).map(Stop::outcome).contains(Outcome.STEP_LIMIT);
        assertThat(fresh.beforeModelCall(7, 2)).isEmpty();
    }

    @Test
    void aLongResultIsCutToTheCapAndSaysHowMuchWasLeftOut() {
        String text = IntStream.rangeClosed(1, 200).mapToObj(i -> "Line " + i + " of the ledger rollback runbook.")
                .collect(Collectors.joining("\n"));

        String cut = ResultLimiter.limit(text, 300);

        assertThat(TokenEstimator.estimate(cut)).isLessThanOrEqualTo(300);
        assertThat(cut).startsWith("Line 1 of").containsPattern("\\[\\.\\.\\. \\d+ of 200 lines left out");
        assertThat(ResultLimiter.limit("short", 300)).isEqualTo("short");
    }

    @Test
    void aPassageFoundAgainKeepsItsFirstLabelAndLiveDataIsLabelledApart() {
        EvidenceLedger ledger = new EvidenceLedger();

        assertThat(ledger.file(WHAT_MOVES_AN_INVOICE_TO_PAID).passage().label()).isEqualTo("S1");
        EvidenceLedger.Filed again = ledger.file(WHAT_MOVES_AN_INVOICE_TO_PAID);
        assertThat(again.passage().label()).isEqualTo("S1");
        assertThat(again.seenBefore()).isTrue();
        assertThat(ledger.fileData("payments/INV-1", "Payment delivery INV-1", "state: delivered")).isEqualTo("D1");
        assertThat(ledger.fileDocument("invoice-status", 3, "How invoice status changes", "...")).isEqualTo("S2");
        assertThat(ledger.sources()).hasSize(3);
    }

    @Test
    void aPassageLeftOutForLengthGetsNoLabelAndIsShownInFullWhenItFitsLater() {
        EvidenceLedger ledger = new EvidenceLedger();
        var small = new com.agenticsystemdesign.rag.retrieve.Passage("", "invoice-status", 1, 1, 0, "Invoices",
                "Status", "An invoice is paid when the confirmation arrives.", 12, java.util.List.of());
        var big = new com.agenticsystemdesign.rag.retrieve.Passage("", "payment-events", 1, 2, 0, "Events",
                "Delivery", "retried ".repeat(400), 400, java.util.List.of());

        EvidenceLedger.Shown first = ledger.show(java.util.List.of(big, small), 200);

        // The big passage didn't fit: it isn't filed, so it has no label the model could cite.
        assertThat(first.labels()).containsExactly("S1");
        assertThat(first.leftOut()).isEqualTo(1);
        assertThat(first.text()).contains("invoice-status").doesNotContain("payment-events")
                .contains("1 more passage(s) left out");
        assertThat(ledger.sources()).hasSize(1);

        // Found again with room to spare, it is shown in full under a new label, not as "seen before".
        EvidenceLedger.Shown second = ledger.show(java.util.List.of(big), 2_000);
        assertThat(second.labels()).containsExactly("S2");
        assertThat(second.text()).contains("payment-events").doesNotContain("again: shown above");
    }

    @Test
    void theRepairLimitStopsTheNextToolCallInsideTheSameReply() {
        InvestigationCaps caps = new InvestigationCaps(8, 3, Duration.ofSeconds(180), java.time.InstantSource.system());

        assertThat(caps.beforeToolCall(2)).isEmpty();
        assertThat(caps.beforeToolCall(3)).map(Stop::outcome).contains(Outcome.REPAIR_LIMIT);
    }
}
