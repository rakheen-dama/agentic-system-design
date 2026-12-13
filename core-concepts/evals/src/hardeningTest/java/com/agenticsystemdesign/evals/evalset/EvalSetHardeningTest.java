package com.agenticsystemdesign.evals.evalset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.evals.Conflict;
import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The eval set's history and admission rules, held by the schema as well as the code: a split history that only
 * grows and never goes back to HELD_OUT, and no case (or admitted draft) without a fixture and an expected outcome.
 */
@EvalsTest
class EvalSetHardeningTest {

    @Autowired
    Drafts drafts;

    @Autowired
    JdbcCaseStore cases;

    @Autowired
    ShopSeeder shop;

    @Autowired
    CaseSeeder evalSet;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void seed() {
        shop.seed();
        evalSet.seed();
    }

    @Test
    void theSplitHistoryOnlyGrowsAndATuningCaseIsNeverHeldOutAgain() {
        String tuning = "declined-refund";
        assertThat(cases.currentSplit(tuning)).contains(Split.TUNING);
        int rows = splitRows(tuning);

        assertThatThrownBy(() -> jdbc.sql("update case_splits set split = 'HELD_OUT' where case_id = ?")
                .param(tuning).update()).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("delete from case_splits where case_id = ?").param(tuning).update())
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("""
                insert into case_splits (case_id, split, reason) values (?, 'HELD_OUT', 'hide it again')""")
                .param(tuning).update()).hasMessageContaining("has been TUNING");

        StoredCase seeded = cases.active().stream().filter(c -> c.caseId().equals(tuning)).findFirst().orElseThrow();
        assertThatThrownBy(() -> cases.admit(seeded.body(), new Provenance("curated", "test", "author", null, null),
                Split.HELD_OUT)).as("a state conflict (409), not a bad request").isInstanceOf(Conflict.class)
                .hasMessageContaining("has been TUNING");

        assertThat(splitRows(tuning)).isEqualTo(rows);
        assertThat(cases.currentSplit(tuning)).contains(Split.TUNING);
    }

    @Test
    void aDraftWithoutAnExpectedOutcomeIsRefusedAtReviewAndStaysPending() {
        String draftId = "draft-" + UUID.randomUUID().toString().substring(0, 8);
        String caseId = "no-expected-" + draftId;
        jdbc.sql("""
                        insert into case_drafts (draft_id, body, drafted_by) values (?, cast(? as jsonb), 'a bulk draft')""")
                .params(draftId, """
                        {"caseId": "%s", "category": "COMMON", "customerId": "c-3001",
                         "message": "Can I return order T-3001?",
                         "fixture": {"asOf": "2026-12-13", "orders": []},
                         "expected": null}""".formatted(caseId))
                .update();

        assertThatThrownBy(() -> drafts.review(draftId, "author", Drafts.Decision.ADMIT, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("has no expected outcome");
        assertThat(drafts.pending()).extracting(Drafts.Draft::draftId).contains(draftId);
        assertThat(cases.currentSplit(caseId)).as("nothing admitted").isEmpty();

        // The table refuses such a case too, whoever writes it.
        assertThatThrownBy(() -> jdbc.sql("""
                insert into cases (case_id, version, category, body, fixture_hash, source, drafted_by, reviewed_by,
                                   reviewed_at)
                values (?, 1, 'COMMON', '{"expected": null, "fixture": {}}', 'h', 'curated', 'x', 'author', now())
                """).param(caseId).update()).hasMessageContaining("check");

        drafts.review(draftId, "author", Drafts.Decision.REJECT, "no expected outcome", null);
    }

    private int splitRows(String caseId) {
        return jdbc.sql("select count(*) from case_splits where case_id = ?").param(caseId).query(Integer.class)
                .single();
    }
}
