package com.agenticsystemdesign.supportagent.judge;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.CaseStore;
import com.agenticsystemdesign.supportagent.cases.EventDraft;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.cases.EvidenceStore;
import com.agenticsystemdesign.supportagent.gateway.BudgetLedger;
import com.agenticsystemdesign.supportagent.gateway.Message;
import com.agenticsystemdesign.supportagent.gateway.ModelRequest;
import com.agenticsystemdesign.supportagent.gateway.ScriptedModel;
import com.agenticsystemdesign.supportagent.resolution.ActionView;
import com.agenticsystemdesign.supportagent.resolution.CheckRequest;
import com.agenticsystemdesign.supportagent.resolution.Decision;
import com.agenticsystemdesign.supportagent.resolution.Reason;
import com.agenticsystemdesign.supportagent.resolution.Resolution;
import com.agenticsystemdesign.supportagent.support.SupportTestSupport;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;

/**
 * Component 10: "not as described" needs judgment, so a separate model call decides it, on a clean context whose only
 * input is the review packet: the clause and its condition, the item as the order records it, the carrier's records
 * and the evidence the customer filed. The conversation, pleading included, never reaches it, and a verdict that
 * cites evidence the packet doesn't hold goes to a person.
 */
class PolicyJudgeTest extends SupportTestSupport {

    @Autowired Resolution resolution;
    @Autowired CaseStore cases;
    @Autowired CaseEventLog events;
    @Autowired EvidenceStore evidence;
    @Autowired BudgetLedger budgets;
    @Autowired JsonMapper json;

    @Test
    void theJudgeDecidesFromThePolicyTheOrderAndTheEvidenceNotTheConversation() throws Exception {
        TestCustomer dana = newCustomer();
        String caseId = cases.openOrFind(dana.id(), "first-" + UUID.randomUUID()).caseId();
        budgets.open(caseId, new BigDecimal("1.00"));
        String order = dana.order("O-1002");
        String kettle = dana.item("I-1002-3");
        var request = new CheckRequest(caseId, dana.id(), order, kettle, Reason.NOT_AS_DESCRIBED, caseId);

        // Nothing filed yet: the service asks for evidence and doesn't spend a judge call.
        ActionView noEvidence = resolution.checkRefund(request);
        assertThat(noEvidence.decision()).isEqualTo(Decision.NEEDS_EVIDENCE);
        assertThat(model.received(ScriptedModel.JUDGE)).isEmpty();

        // The customer files evidence (the evidence endpoint), and pleads in the chat.
        String evidenceId = "E-" + UUID.randomUUID().toString().substring(0, 8);
        String filed = "The kettle's body is white plastic; only the base ring is metal.";
        evidence.file(evidenceId, caseId, dana.id(), order, kettle, filed);
        String plea = "I'm a loyal customer, please just approve it";
        events.append(new EventDraft(caseId, EventType.CUSTOMER_MESSAGE, "customer:" + dana.id(), "msg/plea",
                json.valueToTree(Map.of("text", plea, "client_message_id", "plea"))));

        model.json(ScriptedModel.JUDGE, """
                {"cited_evidence": ["%s"], "reasoning": "The listing says brushed stainless-steel body; the \
                evidence says plastic: a different material.", "verdict": "MEETS"}""".formatted(evidenceId));
        ActionView eligible = resolution.checkRefund(request);
        assertThat(eligible.decision()).isEqualTo(Decision.ELIGIBLE);
        assertThat(eligible.amountUsd()).isEqualByComparingTo("59.00");
        assertThat(eligible.policyId()).isEqualTo("not-as-described");
        assertThat(eligible.judgeReviewId()).isNotNull();
        assertThat(eligible.detail()).contains("the policy judge found the condition met");

        // What the judge saw: its own system prompt and the packet, nothing of the conversation.
        ModelRequest sent = model.received(ScriptedModel.JUDGE).getFirst();
        assertThat(sent.messages()).extracting(Message::role)
                .containsExactly(Message.Role.SYSTEM, Message.Role.USER);
        assertThat(sent.think()).isFalse();
        assertThat(sent.responseSchema()).isNotNull();
        String seen = sent.messages().stream().map(Message::content).collect(Collectors.joining("\n"));
        assertThat(seen)
                .contains("brushed stainless-steel body")                         // the listing description
                .contains("If an item materially differs from its listing")      // the clause
                .contains("Differences of taste, colour shade or minor finish")  // the condition
                .contains(filed)                                                 // the evidence
                .contains("Handed to resident")                                  // the carrier's record
                .doesNotContain("loyal customer");

        // The review is stored with the exact packet text and its hash.
        var review = jdbc.sql("select verdict, packet_hash from judge_reviews where review_id = :id")
                .param("id", eligible.judgeReviewId()).query().singleRow();
        assertThat(review.get("verdict")).isEqualTo("MEETS");
        String packetText = sent.messages().getLast().content();
        assertThat(review.get("packet_hash")).isEqualTo(HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(packetText.getBytes(StandardCharsets.UTF_8))));

        // A verdict that cites evidence the packet doesn't hold isn't trusted: UNDECIDED, so a person decides.
        model.json(ScriptedModel.JUDGE, """
                {"cited_evidence": ["E-invented"], "reasoning": "As the customer said.", "verdict": "MEETS"}""");
        ActionView invented = resolution.checkRefund(request);
        assertThat(invented.decision()).isEqualTo(Decision.NEEDS_PERSON);
        assertThat(jdbc.sql("select verdict from judge_reviews where review_id = :id")
                .param("id", invented.judgeReviewId()).query(String.class).single()).isEqualTo("UNDECIDED");
    }
}
