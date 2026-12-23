package com.agenticsystemdesign.codereviewbot.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.codereviewbot.evals.Benchmark;
import com.agenticsystemdesign.codereviewbot.gateway.Role;
import com.agenticsystemdesign.codereviewbot.support.ReviewTestSupport;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/** Production shows what the benchmark lacks: false alarms from the people who get them, misses from audits. */
class LearningTest extends ReviewTestSupport {

    @Autowired Learning learning;
    @Autowired Benchmark benchmark;

    @Test
    void aDisputedCommentBecomesACaseOnlyWhenASecondPersonAgrees() throws Exception {
        String review = aReviewThatFlagsTheCalendar();
        learning.feedback(review, 2, "tomas", Learning.Says.WONT_FIX, "not this season");
        assertThat(learning.candidates()).noneMatch(c -> c.reviewId().equals(review));

        learning.feedback(review, 2, "priya", Learning.Says.WRONG, "contains() still decides each day");
        var candidate = learning.candidates().stream().filter(c -> c.reviewId().equals(review)).findFirst().orElseThrow();
        assertThat(cases()).doesNotContain("production-" + candidate.id());

        assertThatThrownBy(() -> learning.decide(candidate.id(), true, "priya"))
                .isInstanceOf(DataIntegrityViolationException.class);
        learning.decide(candidate.id(), true, "lee");
        assertThat(cases()).contains("production-" + candidate.id());
        jdbc.sql("delete from candidate_cases where id = :i").param("i", candidate.id()).update();
    }

    @Test
    void whatASilentReviewMissedIsFoundByAuditingIt() throws Exception {
        int pull = openSeasonPull();
        model.on(Role.REVIEWER).calls("report_findings", "{\"findings\":[]}");
        String review = requestReview(pull);
        outcomeOf(review);

        assertThat(learning.sample(100)).anyMatch(a -> a.reviewId().equals(review) && a.posted() == 0);
        learning.audit(review, "lee", SEASON, List.of(RENT), "rent is a day short");
        assertThat(learning.sample(100)).noneMatch(a -> a.reviewId().equals(review));
        assertThat(learning.candidates()).anyMatch(c -> c.reviewId().equals(review) && c.kind().equals("MISSED_BUG"));
    }

    private String aReviewThatFlagsTheCalendar() throws Exception {
        int pull = openSeasonPull();
        reviewerSuspectsBothCallers();
        model.on(Role.VERIFIER, "verifier/1").calls("give_verdict", verdict("SUPPORTED", "Yes.", RENT, 19));
        model.on(Role.VERIFIER, "verifier/2").calls("give_verdict", verdict("SUPPORTED", "Yes.", CALENDAR, 16));
        String review = requestReview(pull);
        assertThat(outcomeOf(review)).isEqualTo("FINDINGS");
        return review;
    }

    private List<String> cases() {
        return benchmark.cases("TUNING").stream().map(c -> c.id()).toList();
    }
}
