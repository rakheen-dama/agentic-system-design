package com.agenticsystemdesign.codereviewbot.publish;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codereviewbot.gateway.Role;
import com.agenticsystemdesign.codereviewbot.support.ReviewTestSupport;
import io.temporal.testing.TestWorkflowEnvironment;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A finished review outlives an outage of GitHub's: it used to be dropped after five attempts. */
class GitHubOutageTest extends ReviewTestSupport {

    @Autowired TestWorkflowEnvironment temporal;

    @Test
    void aReviewIsStillPostedOnceAfterAnOutageOfManyAttempts() throws Exception {
        int pull = openSeasonPull();
        model.on(Role.REVIEWER).calls("report_findings", "{\"findings\":[]}");
        github.refuseNext(8);
        String review = requestReview(pull);
        for (int i = 0; i < 20 && posted(pull).isEmpty(); i++) {
            temporal.sleep(Duration.ofMinutes(1));   // the test server's clock: no real waiting
        }
        assertThat(outcomeOf(review)).isEqualTo("NO_BUGS");
        assertThat(posted(pull)).hasSize(1);
    }
}
