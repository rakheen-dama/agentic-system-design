package com.agenticsystemdesign.evals.evalset;

import com.agenticsystemdesign.evals.seed.Seeder;
import com.agenticsystemdesign.evals.seed.Yaml;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Loads the curated eval set ({@code evalset/cases.yaml}) through {@link CaseStore#admit}, the only way in, with
 * its provenance: drafted by Claude, approved by the author as a set. Loads the bulk drafts
 * ({@code evalset/drafts.yaml}) into case_drafts, where they wait for a review. Idempotent: a case that exists is
 * left as it is (an edit would be a new version, made by a review, not by a seed).
 */
@Component
public class CaseSeeder implements Seeder {

    static final String REVIEWER = "author (approved as a set, 2026-12-13)";
    private static final Instant REVIEWED_AT = Instant.parse("2026-12-13T00:00:00Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final CaseStore cases;
    private final JdbcClient jdbc;

    public CaseSeeder(CaseStore cases, JdbcClient jdbc) {
        this.cases = cases;
        this.jdbc = jdbc;
    }

    /** After the shop (10): a case's fixture hash names the policies in force on its date. */
    @Override
    public int order() {
        return 20;
    }

    @Override
    public void seed() {
        for (JsonNode node : Yaml.read("evalset/cases.yaml").get("cases")) {
            EvalCase body = Yaml.convert(node, EvalCase.class);
            boolean exists = jdbc.sql("select count(*) from cases where case_id = ?").param(body.caseId())
                    .query(Long.class).single() > 0;
            if (!exists) {
                cases.admit(body, new Provenance("curated", "claude", REVIEWER, REVIEWED_AT,
                        node.path("note").asString(null)), Split.valueOf(node.get("split").asString()));
            }
        }
        for (JsonNode draft : Yaml.read("evalset/drafts.yaml").get("drafts")) {
            jdbc.sql("""
                            insert into case_drafts (draft_id, body, drafted_by) values (?, cast(? as jsonb), ?)
                            on conflict (draft_id) do nothing""")
                    .params(draft.get("draftId").asString(), JSON.writeValueAsString(draft.get("body")),
                            draft.get("draftedBy").asString())
                    .update();
        }
    }
}
