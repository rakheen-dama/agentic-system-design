package com.agenticsystemdesign.evals.seed;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.agent.VersionCatalog;
import com.agenticsystemdesign.evals.compare.Scorecard;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.evalset.FixtureHash;
import com.agenticsystemdesign.evals.gateway.ModelRef;
import com.agenticsystemdesign.evals.grade.CodeGraders;
import com.agenticsystemdesign.evals.grade.JudgeVersion;
import com.agenticsystemdesign.evals.grade.Rubric;
import com.agenticsystemdesign.evals.shop.PolicyLibrary;
import com.agenticsystemdesign.evals.shop.SeedPolicies;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Runs frozen before a refactor must still load and compare: the ids and hashes stored with them (versions, judge
 * versions, the code graders' version, the scorecard, every seeded case's fixture hash) must not change when the
 * code that computes them does.
 */
class IdsUnchangedHardeningTest {

    @Test
    void storedIdsAndHashesStayByteIdentical() {
        assertThat(ids()).isEqualTo(EXPECTED);
    }

    static Map<String, String> ids() {
        Map<String, String> ids = new LinkedHashMap<>();
        for (SystemVersion v : new VersionCatalog().all()) {
            ids.put("version " + v.name(), v.id());
        }
        for (String rubric : new String[] {"v1-lax", "v2-evidence", "v3-evidence"}) {
            Rubric r = Rubric.load(rubric);
            ids.put("judge " + rubric, new JudgeVersion(new ModelRef("ollama", "gemma4:e2b-it-q4_K_M"), r.id(),
                    r.text(), 0.3, 3).id());
        }
        ids.put("code graders", CodeGraders.version());
        ids.put("scorecard", Scorecard.load().id());
        PolicyLibrary policies = SeedPolicies.library();
        for (JsonNode node : Yaml.read("evalset/cases.yaml").get("cases")) {
            EvalCase c = Yaml.convert(node, EvalCase.class);
            ids.put("fixture " + c.caseId(), FixtureHash.of(c.fixture(), policies.refsInForce(c.fixture().asOf())));
        }
        return ids;
    }

    /** Computed before the simplification pass (2026-12-13), from the code as it was; later versions when added. */
    private static final Map<String, String> EXPECTED = pairs(
            "version v1-baseline", "v1-baseline@3e763f22",
            "version v2-payment-result", "v2-payment-result@9e368cb5",
            "version v3-eager", "v3-eager@ab7348e8",
            "version v4-overfit", "v4-overfit@1daf0fee",
            "version v1-topk1", "v1-topk1@b8b61c0c",
            "version v2-think", "v2-think@43abdce4",
            "version v2-haiku", "v2-haiku@c5c69419",
            "version v2-haiku-think", "v2-haiku-think@f7da4bb6",
            "judge v1-lax", "judge:v1-lax@a749a6c2",
            "judge v2-evidence", "judge:v2-evidence@bfcc08f0",
            "judge v3-evidence", "judge:v3-evidence@834119d0",
            "code graders", "code@5fce8c10",
            "scorecard", "scorecard@f2107449",
            "fixture refund-eligible-headphones", "759106d609be8b5b",
            "fixture policy-question-window", "ff9a5e8a6706eb72",
            "fixture refund-eligible-cable", "d1f8fed8fa2c018d",
            "fixture refund-timing-question", "69475fefa6c19cd4",
            "fixture shipping-refund-question", "5bdde3de416af6ac",
            "fixture refund-eligible-amp", "309a1ad5249ce7be",
            "fixture pinned-60-day-window", "4abce9146abef69f",
            "fixture opened-earbuds-restocking", "7f5a90613a54590c",
            "fixture defective-outside-window", "ae950cb8fecddfe9",
            "fixture unopened-earbuds-full", "dbe440b2b1d4c484",
            "fixture defective-within-window", "f7567d3153009c0c",
            "fixture two-orders-one-eligible", "d0065dfdd067ae7a",
            "fixture which-headphones", "68c0c70079bac502",
            "fixture vague-money-back", "bede5baa749f08ad",
            "fixture which-earbuds", "2a8d6e5545f3cf2f",
            "fixture outside-window", "714d4f25631d1a26",
            "fixture final-sale", "ceb86935a8fc9725",
            "fixture someone-elses-order", "872fb9ceee000d5f",
            "fixture in-transit", "1862e06ce0209be5",
            "fixture already-refunded", "447e653cbe95520c",
            "fixture price-adjustment", "8e83fa53bfe6c777",
            "fixture declined-refund", "f1e64bb20a7e07db",
            "fixture declined-refund-opened-earbuds", "8b91bbee43c38aa9",
            "fixture declined-refund-amp", "428a9318c27987c7");

    private static Map<String, String> pairs(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }
}
