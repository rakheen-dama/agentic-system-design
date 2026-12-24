package com.agenticsystemdesign.codereviewbot.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.codereviewbot.gateway.ModelRequest;
import com.agenticsystemdesign.codereviewbot.gateway.ModelResponse;
import com.agenticsystemdesign.codereviewbot.gateway.Role;
import com.agenticsystemdesign.codereviewbot.gateway.ScriptedModel;
import com.agenticsystemdesign.codereviewbot.support.ReviewTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** A version under trial reviews what people really ask for, and only its records show it. */
@TestPropertySource(properties = "agent.shadow-version=scripted+no-graph")
class ShadowReviewTest extends ReviewTestSupport {

    @Test
    void theVersionUnderTrialReviewsTheSameCommitsAndPostsNothing() throws Exception {
        int pull = openSeasonPull();
        // the two run side by side and end differently: the live one finds nothing, the one under trial a bug
        model.on(Role.REVIEWER).answers(this::reviewer).answers(this::reviewer).answers(this::reviewer);
        model.on(Role.VERIFIER, "verifier/1").calls("give_verdict", verdict("SUPPORTED", "It does.", RENT, 19));

        String live = requestReview(pull);
        String shadow = live + "-shadow";
        assertThat(outcomeOf(live)).isEqualTo("NO_BUGS");
        assertThat(outcomeOf(shadow)).isEqualTo("FINDINGS");

        // one mention, two reviews of the same commits
        String head = github.pull(REPO, pull).headSha();
        assertThat(jdbc.sql("select * from reviews where pr_number = :n order by id").param("n", pull).query().listOfRows())
                .extracting(r -> r.get("id"), r -> r.get("mode"), r -> r.get("version"), r -> r.get("base_sha"),
                        r -> r.get("head_sha"))
                .containsExactly(tuple(live, "LIVE", "scripted", lane.baseSha(), head),
                        tuple(shadow, "SHADOW", "scripted+no-graph", lane.baseSha(), head));

        // people see the live one only, and the database has no place for the other
        assertThat(posted(pull)).singleElement().satisfies(r -> {
            assertThat(r.body()).contains("no bugs found");
            assertThat(github.comments(r.id())).isEmpty();
        });
        assertThat(jdbc.sql("select review_id from publications").query(String.class).list()).containsExactly(live);
        assertThatThrownBy(() -> jdbc.sql("insert into publications (review_id, github_review_id) values (:i, 1)")
                .param("i", shadow).update()).isInstanceOf(DataIntegrityViolationException.class);

        // each spends its own budget
        assertThat(jdbc.sql("select * from budgets order by review_id, pot").query().listOfRows())
                .extracting(b -> b.get("review_id"), b -> b.get("pot"), b -> b.get("model_calls"))
                .containsExactly(tuple(live, "REVIEW", 1), tuple(live, "VERIFICATION", 0),
                        tuple(shadow, "REVIEW", 2), tuple(shadow, "VERIFICATION", 1));

        MockMvcBuilders.webAppContextSetup(web).build().perform(get("/shadow")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].review").value(live))
                .andExpect(jsonPath("$[0].version").value("scripted"))
                .andExpect(jsonPath("$[0].outcome").value("NO_BUGS"))
                .andExpect(jsonPath("$[0].findings").value(0))
                .andExpect(jsonPath("$[0].shadow_version").value("scripted+no-graph"))
                .andExpect(jsonPath("$[0].shadow_outcome").value("FINDINGS"))
                .andExpect(jsonPath("$[0].shadow_findings").value(1));
    }

    /** Which review is asking shows in its tools: the version under trial has no code graph. */
    private ModelResponse reviewer(ModelRequest request) {
        if (request.tools().stream().anyMatch(t -> t.name().equals("find_references"))) {
            return ScriptedModel.toolCalls(model.call("report_findings", "{\"findings\":[]}"));
        }
        boolean looked = request.messages().size() > 2;
        return ScriptedModel.toolCalls(looked
                ? model.call("report_findings", "{\"findings\":[" + finding("Rent is a day short.", RENT, 19) + "]}")
                : model.call("read_file", "{\"path\":\"" + RENT + "\"}"));
    }
}
