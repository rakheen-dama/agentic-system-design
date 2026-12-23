package com.agenticsystemdesign.codereviewbot.live;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codereviewbot.support.ReviewTestSupport;
import java.time.Duration;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * The lead example on real models (AGENT_MODEL_PROFILE, default mixed). What the model finds is reported, not asserted;
 * asserted is what must hold whatever it finds.
 */
@Tag("live")
@TestPropertySource(properties = "agent.model.profile=${AGENT_MODEL_PROFILE:mixed}")
class CodeReviewLiveTest extends ReviewTestSupport {

    @Test
    void reviewsTheSeasonPullRequest() throws Exception {
        int pull = openSeasonPull();
        String review = requestReview(pull);
        Awaitility.await().atMost(Duration.ofMinutes(11)).pollInterval(Duration.ofSeconds(1)).until(() -> "DONE".equals(
                jdbc.sql("select status from reviews where id = :i").param("i", review).query(String.class).single()));

        System.out.println("LIVE review: " + jdbc.sql("select outcome, cut_short, finished_at - created_at as took from reviews where id = :i")
                .param("i", review).query().singleRow());
        jdbc.sql("""
                        select role, author, model, outcome, input_tokens, cached_tokens, output_tokens, reasoning_tokens,
                               cost_usd, latency_ms from model_calls where review_id = :i order by id""")
                .param("i", review).query().listOfRows().forEach(r -> System.out.println("LIVE call: " + r));
        jdbc.sql("select author, seq, left(body::text, 700) as body from turns where review_id = :i and kind <> 'SYSTEM' and seq > 2 order by created_at")
                .param("i", review).query().listOfRows().forEach(r -> System.out.println("LIVE turn: " + r));
        jdbc.sql("""
                        select f.seq, f.line, f.severity, f.explanation, v.verdict, v.reason
                        from findings f left join verdicts v on v.review_id = f.review_id and v.finding_seq = f.seq
                        where f.review_id = :i""")
                .param("i", review).query().listOfRows().forEach(r -> System.out.println("LIVE finding: " + r));
        posted(pull).forEach(r -> {
            System.out.println("LIVE posted: " + r.body());
            github.comments(r.id()).forEach(c -> System.out.println("LIVE comment: " + c));
        });

        assertThat(posted(pull)).hasSize(1);
        assertThat(jdbc.sql("select bool_and(spent_usd <= cap_usd) from budgets where review_id = :i").param("i", review)
                .query(Boolean.class).single()).isTrue();
    }
}
