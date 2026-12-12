package com.agenticsystemdesign.llmfundamentals.policy;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.llmfundamentals.conversation.ConversationView;
import com.agenticsystemdesign.llmfundamentals.gateway.Message;
import com.agenticsystemdesign.llmfundamentals.grounding.GroundingCheck;
import com.agenticsystemdesign.llmfundamentals.policy.PromptAssembler.FieldOrder;
import com.agenticsystemdesign.llmfundamentals.policy.PromptAssembler.PolicyScope;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Components 7 and 8: the application picks the policy version, and checks the model's evidence. */
class PolicyAndGroundingTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 12);
    private final PolicyStore store = new PolicyStore();
    private final PromptAssembler assembler = new PromptAssembler(store);

    @Test
    void theOrderDatePicksThePolicyVersion() {
        assertThat(store.applicable(store.order("A0901")).orElseThrow().version()).isEqualTo("v1");
        assertThat(store.applicable(store.order("A1002")).orElseThrow().version()).isEqualTo("v2");
    }

    @Test
    void noPolicyCoversGiftCards() {
        assertThat(store.applicable(store.order("A1005"))).isEmpty();
    }

    @Test
    void theStablePartComesFirstAndTheQuestionLast() {
        Policy v2 = store.applicable(store.order("A1003")).orElseThrow();

        List<Message> messages = assembler.assemble(new PromptAssembler.Input(PolicyScope.APPLICABLE, FieldOrder.EVIDENCE_FIRST, v2,
                store.order("A1003"), "It arrived cracked", ConversationView.EMPTY, TODAY, false));

        assertThat(messages.getFirst().content()).contains("[R2-3]").doesNotContain("[R1-1]").doesNotContain("A1003");
        assertThat(messages.getLast().content()).contains("A1003").contains("7 days before today")
                .endsWith("It arrived cracked");
    }

    @Test
    void theSameRequestTwiceHasTheSamePrefixUnlessTheCacheIsBusted() {
        Policy v2 = store.applicable(store.order("A1001")).orElseThrow();
        var in = new PromptAssembler.Input(PolicyScope.APPLICABLE, FieldOrder.EVIDENCE_FIRST, v2, store.order("A1001"), "q",
                ConversationView.EMPTY, TODAY, false);
        var busted = new PromptAssembler.Input(PolicyScope.APPLICABLE, FieldOrder.EVIDENCE_FIRST, v2, store.order("A1001"), "q",
                ConversationView.EMPTY, TODAY, true);

        assertThat(assembler.assemble(in).getFirst()).isEqualTo(assembler.assemble(in).getFirst());
        assertThat(assembler.assemble(busted).getFirst().content()).startsWith("Request time:");
    }

    @Test
    void evidenceFirstAsksForTheDecisionLastInBothTheSchemaAndTheInstructions() {
        Policy v2 = store.all().get(1);
        String system = assembler.assemble(new PromptAssembler.Input(PolicyScope.APPLICABLE, FieldOrder.EVIDENCE_FIRST,
                v2, store.order("A1004"), "q", ConversationView.EMPTY, TODAY, false)).getFirst().content();

        assertThat(system.indexOf("\"citedClauseId\"")).isLessThan(system.indexOf("\"decision\""));
        assertThat(FieldOrder.EVIDENCE_FIRST.schema().path("properties").propertyNames())
                .containsExactly("citedClauseId", "quote", "answer", "decision");
        assertThat(FieldOrder.DECISION_FIRST.schema().path("properties").propertyNames().iterator().next())
                .isEqualTo("decision");
    }

    @Test
    void aCitationFromTheSupersededVersionIsNamedAsSuch() {
        Policy v2 = store.applicable(store.order("A1002")).orElseThrow();

        var verdict = GroundingCheck.verify("R1-1", "within 30 days of delivery", v2, store.all());

        assertThat(verdict.grounded()).isFalse();
        assertThat(verdict.reason()).contains("policy v1, which does not govern this order");
    }

    @Test
    void aQuoteTooShortToShowAnythingIsNotEvidence() {
        // CodeRabbit: "." normalised to "", and every clause contains "".
        Policy v2 = store.all().get(1);

        assertThat(GroundingCheck.verify("R2-1", ".", v2, store.all()).grounded()).isFalse();
        assertThat(GroundingCheck.verify("R2-1", "the", v2, store.all()).grounded()).isFalse();
        assertThat(GroundingCheck.verify("R2-1", "within 45 days of delivery", v2, store.all()).grounded()).isTrue();
    }

    @Test
    void anInventedClauseOrAQuoteThatIsNotThereFails() {
        Policy v2 = store.all().get(1);

        assertThat(GroundingCheck.verify("R9-9", "anything", v2, store.all()).grounded()).isFalse();
        assertThat(GroundingCheck.verify("R2-1", "within 90 days of delivery", v2, store.all()).grounded()).isFalse();
    }

    @Test
    void aVerbatimQuoteIsGroundedWhateverItsCaseAndPunctuation() {
        Policy v2 = store.all().get(1);

        var verdict = GroundingCheck.verify("r2-3", "\"Eligible for a full refund if the customer reports the "
                + "damage within 14 days of delivery.\"", v2, store.all());

        assertThat(verdict.grounded()).as(verdict.reason()).isTrue();
    }
}
