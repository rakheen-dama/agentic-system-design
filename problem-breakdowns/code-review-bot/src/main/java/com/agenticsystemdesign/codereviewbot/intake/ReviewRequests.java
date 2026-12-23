package com.agenticsystemdesign.codereviewbot.intake;

import com.agenticsystemdesign.codereviewbot.AgentProperties;
import com.agenticsystemdesign.codereviewbot.gateway.ModelGateway;
import com.agenticsystemdesign.codereviewbot.github.GitHub;
import com.agenticsystemdesign.codereviewbot.review.ReviewRecords;
import com.agenticsystemdesign.codereviewbot.review.ReviewVersion;
import com.agenticsystemdesign.codereviewbot.review.ReviewWorkflow;
import com.agenticsystemdesign.codereviewbot.snapshot.ReviewScope;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowOptions;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Turns a delivery into a review.
 *
 * <p>Guarantee: one delivery, one review, and an accepted request is never lost. The review is a committed row before
 * GitHub gets its 202, keyed by the delivery id, and its id is the workflow's. GitHub doesn't redeliver by itself, so
 * if this process dies between the row and the workflow, {@link #startWaiting} finds the row and starts it.
 */
@Component
@EnableScheduling
public class ReviewRequests {

    private static final Logger LOG = LoggerFactory.getLogger(ReviewRequests.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final GitHub github;
    private final ReviewRecords reviews;
    private final ModelGateway gateway;
    private final WorkflowClient temporal;
    private final AgentProperties.Limits limits;
    private final String shadow;

    ReviewRequests(JdbcClient jdbc, TransactionTemplate tx, GitHub github, ReviewRecords reviews,
                   ModelGateway gateway, WorkflowClient temporal, AgentProperties properties) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.github = github;
        this.reviews = reviews;
        this.gateway = gateway;
        this.temporal = temporal;
        this.limits = properties.limits();
        this.shadow = properties.shadowVersion() == null ? "" : properties.shadowVersion();
        if (!shadow.isBlank()) {
            gateway.requireProfile(ReviewVersion.profile(shadow));
        }
    }

    /** @return the review's id: a new one, or the one this delivery already made */
    public String accept(String deliveryId, String repo, int number, String requester) {
        Optional<String> known = reviewOf(deliveryId);
        if (known.isPresent()) {
            return known.get();
        }
        GitHub.Pull pull = github.pull(repo, number);   // the commits the review is about, from now on
        String review = tx.execute(status -> {
            String id = "rev-" + jdbc.sql("select nextval('review_seq')").query(Long.class).single();
            reviews.create(new ReviewScope(id, repo, pull.baseSha(), pull.headSha()), number, requester, "LIVE",
                    gateway.profile());
            if (!shadow.isBlank()) {     // its own row and budget; its mode leaves it nothing to post with
                reviews.create(new ReviewScope(id + "-shadow", repo, pull.baseSha(), pull.headSha()), number,
                        requester, "SHADOW", shadow);
            }
            if (jdbc.sql("insert into deliveries (delivery_id, review_id) values (:d, :i) on conflict do nothing")
                    .param("d", deliveryId).param("i", id).update() == 0) {
                status.setRollbackOnly();               // the same delivery won the race: keep its review
                return null;
            }
            return id;
        });
        if (review == null) {
            return reviewOf(deliveryId).orElseThrow();
        }
        try {
            start(review);
            if (!shadow.isBlank()) {
                start(review + "-shadow");
            }
        } catch (RuntimeException e) {
            LOG.warn("review {} is saved but its workflow didn't start; it will be retried: {}", review, e.toString());
        }
        return review;
    }

    /**
     * Starts every saved review that has no workflow, or whose workflow ended without an outcome (a long outage, someone
     * stopped it). Starting one that is still running does nothing. What a dead one had saved is found, not repeated.
     */
    @Scheduled(fixedDelayString = "${agent.limits.sweep-every:10s}")
    public void startWaiting() {
        jdbc.sql("select id from reviews where mode <> 'EVAL' and (status = 'QUEUED' and created_at < now() - interval '2 seconds'"
                        + " or status = 'RUNNING' and created_at < now() - interval '15 minutes')")
                .query(String.class).list().forEach(id -> {
                    try {
                        start(id);
                    } catch (RuntimeException e) {
                        LOG.warn("review {} still can't start: {}", id, e.toString());
                    }
                });
    }

    private void start(String reviewId) {
        ReviewWorkflow workflow = temporal.newWorkflowStub(ReviewWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(ReviewWorkflow.TASK_QUEUE).setWorkflowId(reviewId)
                .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_ALLOW_DUPLICATE_FAILED_ONLY).build());
        try {
            WorkflowClient.start(workflow::review, reviewId, ReviewWorkflow.Limits.of(limits));
        } catch (WorkflowExecutionAlreadyStarted running) {
            // it has its workflow
        }
    }

    private Optional<String> reviewOf(String deliveryId) {
        return jdbc.sql("select review_id from deliveries where delivery_id = :d").param("d", deliveryId)
                .query(String.class).optional();
    }
}
