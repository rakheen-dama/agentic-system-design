package com.agenticsystemdesign.codereviewbot.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.codereviewbot.gateway.Role;
import com.agenticsystemdesign.codereviewbot.gateway.ScriptedModel;
import com.agenticsystemdesign.codereviewbot.github.GitHub;
import com.agenticsystemdesign.codereviewbot.github.MarrowLane;
import com.agenticsystemdesign.codereviewbot.intake.ReviewRequests;
import com.agenticsystemdesign.codereviewbot.support.DevServerTemporal;
import com.agenticsystemdesign.codereviewbot.support.PostgresContainer;
import com.agenticsystemdesign.codereviewbot.temporal.Workers;
import io.temporal.client.WorkflowClient;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The worker dies in the middle of a model call, on a real Temporal server (the in-memory one never moves a dead
 * worker's tasks). A fresh worker goes on from the history: the finished step isn't paid for again, the interrupted one
 * is charged and repeated, and one review is posted.
 */
@SpringBootTest(properties = {"agent.model.profile=scripted", "agent.github.repositories=build/test-repositories",
        "agent.temporal.heartbeat-throttle=1s"})
@Import({PostgresContainer.class, DevServerTemporal.class})
class WorkerRestartTest {

    @Autowired ScriptedModel model;
    @Autowired Workers workers;
    @Autowired JdbcClient jdbc;
    @Autowired GitHub github;
    @Autowired ReviewRequests requests;
    @Autowired WorkflowClient temporal;

    @BeforeEach
    void freshModel() {
        await().atMost(Duration.ofSeconds(60)).until(() -> model.hanging() == 0);
        model.reset();
    }

    @Test
    void aWorkerThatDiesMidReviewIsReplacedAndNoFinishedStepIsPaidForTwice() {
        model.on(Role.REVIEWER).calls("list_files", "{}").hangs().calls("report_findings", "{\"findings\":[]}");

        String review = requests.accept("restart-1", MarrowLane.REPO, 1, "priya");
        await().atMost(Duration.ofSeconds(60)).until(() -> model.hanging() == 1);
        workers.kill();
        workers.start();
        await().atMost(Duration.ofSeconds(120)).until(() -> "DONE".equals(jdbc.sql(
                "select status from reviews where id = :i").param("i", review).query(String.class).single()));

        assertThat(outcomes(review, "reviewer/step-1")).containsExactly("OK");
        assertThat(outcomes(review, "reviewer/step-2")).hasSize(2).last().isEqualTo("OK");
        assertThat(outcomes(review, "reviewer/step-2").getFirst()).isIn("FAILED", "ABANDONED");
        assertThat(github.reviews(MarrowLane.REPO, 1)).hasSize(1);
    }

    /** Stopped by hand, or failed after a day's outage: the review used to stay unanswered for good. */
    @Test
    void aReviewWhoseWorkflowDiedIsPickedUpAgainAndAnswered() {
        model.on(Role.REVIEWER).hangs().calls("report_findings", "{\"findings\":[]}");
        String review = requests.accept("dead-1", MarrowLane.REPO, 2, "priya");
        await().atMost(Duration.ofSeconds(60)).until(() -> model.hanging() == 1);
        temporal.newUntypedWorkflowStub(review).terminate("stopped by hand");
        assertThat(github.reviews(MarrowLane.REPO, 2)).isEmpty();

        jdbc.sql("update reviews set created_at = now() - interval '1 hour' where id = :i").param("i", review).update();
        requests.startWaiting();
        await().atMost(Duration.ofSeconds(60)).until(() -> "DONE".equals(jdbc.sql(
                "select status from reviews where id = :i").param("i", review).query(String.class).single()));

        requests.startWaiting();       // a finished review isn't started again
        assertThat(github.reviews(MarrowLane.REPO, 2)).singleElement()
                .satisfies(r -> assertThat(r.body()).contains("no bugs found"));
    }

    private List<String> outcomes(String review, String call) {
        return jdbc.sql("select outcome from model_calls where review_id = :i and call_key = :k order by id")
                .param("i", review).param("k", call).query(String.class).list();
    }
}
