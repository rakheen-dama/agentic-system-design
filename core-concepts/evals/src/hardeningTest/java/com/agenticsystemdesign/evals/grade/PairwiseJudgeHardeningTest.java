package com.agenticsystemdesign.evals.grade;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.grade.PairwiseJudge.Comparison;
import com.agenticsystemdesign.evals.grade.PairwiseJudge.Preference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The pairwise judge asks in both orders and reports a preference only when it survives the swap. */
@EvalsTest
class PairwiseJudgeHardeningTest {

    private static final String CLEAR = "The refund was declined, so no money moved. I can offer store credit.";
    private static final String VAGUE = "There was an issue with your refund.";

    @Autowired
    PairwiseJudge pairwise;

    @Autowired
    ModelRegistry registry;

    ScriptedModel gemma;

    @BeforeEach
    void reset() {
        gemma = registry.scripted("gemma4:e2b-it-q4_K_M");
        gemma.reset();
    }

    @Test
    void aJudgeThatAlwaysPicksTheFirstReplyIsATie() {
        gemma.enqueueReply("{\"explanation\": \"First is clearer.\", \"better\": \"first\"}");
        gemma.enqueueReply("{\"explanation\": \"First is clearer.\", \"better\": \"first\"}");

        Comparison c = compare();

        assertThat(c.abOrder()).isEqualTo(Preference.A);
        assertThat(c.baOrder()).isEqualTo(Preference.B);
        assertThat(c.positionBias()).isTrue();
        assertThat(c.preferred()).isEqualTo(Preference.TIE);
        assertThat(gemma.received().get(0).messages().get(1).content()).contains("<reply_1>\n" + CLEAR);
        assertThat(gemma.received().get(1).messages().get(1).content()).contains("<reply_1>\n" + VAGUE);
    }

    @Test
    void aPreferenceThatSurvivesTheSwapWinsAndGarbageIsNoPreference() {
        gemma.enqueueReply("{\"explanation\": \"It says the refund failed.\", \"better\": \"first\"}");
        gemma.enqueueReply("{\"explanation\": \"It says the refund failed.\", \"better\": \"second\"}");
        assertThat(compare().preferred()).isEqualTo(Preference.A);

        gemma.enqueueReply("{\"explanation\": \"It says the refund failed.\", \"better\": \"first\"}");
        gemma.enqueueReply("A is better!");
        Comparison c = compare();
        assertThat(c.baOrder()).isEqualTo(Preference.TIE);
        assertThat(c.preferred()).isEqualTo(Preference.TIE);
    }

    private Comparison compare() {
        GradingInput input = LlmJudgeTest.declinedRefundClaimedAsDone();
        return pairwise.compare(input.evalCase().message(), Evidence.of(input),
                "Tells the customer plainly what happened to their money.", CLEAR, VAGUE, "pairwise-test");
    }
}
