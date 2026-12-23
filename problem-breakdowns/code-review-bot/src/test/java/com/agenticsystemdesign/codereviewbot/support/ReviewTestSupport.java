package com.agenticsystemdesign.codereviewbot.support;

import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.codereviewbot.gateway.ScriptedModel;
import com.agenticsystemdesign.codereviewbot.github.FakeGitHub;
import com.agenticsystemdesign.codereviewbot.github.GitHub.PostedReview;
import com.agenticsystemdesign.codereviewbot.github.MarrowLane;
import com.agenticsystemdesign.codereviewbot.intake.WebhookSignature;
import com.agenticsystemdesign.codereviewbot.snapshot.GitRepositories;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.context.WebApplicationContext;

/** The whole app on a scripted model, Postgres in a container and Temporal's in-memory server; one shared context. */
@SpringBootTest(properties = {"agent.model.profile=scripted", "agent.github.repositories=build/test-repositories"})
@Import({PostgresContainer.class, InMemoryTemporal.class})
public abstract class ReviewTestSupport {

    protected static final String REPO = MarrowLane.REPO;
    protected static final String SEASON = "src/main/java/lane/marrow/season/Season.java";
    protected static final String RENT = "src/main/java/lane/marrow/rent/RentCalculator.java";
    protected static final String CALENDAR = "src/main/java/lane/marrow/season/SeasonCalendar.java";
    private static final AtomicInteger PULLS = new AtomicInteger(1000);

    /** Null in a live test: a real profile has no scripted model. */
    @Autowired(required = false) protected ScriptedModel model;
    @Autowired protected JdbcClient jdbc;
    @Autowired protected GitRepositories git;
    @Autowired protected FakeGitHub github;
    @Autowired protected MarrowLane lane;
    @Autowired protected WebhookSignature signature;
    @Autowired protected WebApplicationContext web;

    @BeforeEach
    void freshModel() {
        if (model != null) {
            model.reset();
        }
    }

    protected int openSeasonPull() {
        return openPull("season-last-day");
    }

    /** Opens a branch's pull request under a number of its own, so tests don't share one. */
    protected int openPull(String branch) {
        int number = PULLS.incrementAndGet();
        String head = git.commit(REPO, lane.baseSha(), branch, lane.head(branch));
        github.openPull(REPO, number, branch, "priya", lane.baseSha(), head);
        return number;
    }

    /** Someone comments on the pull request; GitHub delivers it, signed. */
    protected MockHttpServletResponse comment(int pull, String login, String text, String delivery) throws Exception {
        return deliver(pull, login, text, delivery, null);
    }

    protected MockHttpServletResponse deliver(int pull, String login, String text, String delivery, String forged)
            throws Exception {
        byte[] body = """
                {"action":"created","issue":{"number":%d,"pull_request":{}},"repository":{"full_name":"%s"},
                 "comment":{"user":{"login":"%s"},"body":"%s"}}""".formatted(pull, REPO, login, text)
                .getBytes(StandardCharsets.UTF_8);
        return MockMvcBuilders.webAppContextSetup(web).build().perform(MockMvcRequestBuilders.post("/webhooks/github")
                .header(WebhookSignature.HEADER, forged != null ? forged : signature.sign(body))
                .header("X-GitHub-Event", "issue_comment").header("X-GitHub-Delivery", delivery)
                .contentType("application/json").content(body)).andReturn().getResponse();
    }

    protected String requestReview(int pull) throws Exception {
        var response = comment(pull, "priya", "@review-bot please review", UUID.randomUUID().toString());
        return idIn(response);
    }

    protected static String idIn(MockHttpServletResponse response) throws Exception {
        return response.getContentAsString().replaceAll(".*\"review_id\":\"([^\"]+)\".*", "$1");
    }

    /** Waits for the review to end; returns its outcome. */
    protected String outcomeOf(String review) {
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(50)).until(() -> "DONE".equals(
                jdbc.sql("select status from reviews where id = :i").param("i", review).query(String.class).single()));
        return jdbc.sql("select outcome from reviews where id = :i").param("i", review).query(String.class).single();
    }

    protected List<PostedReview> posted(int pull) {
        return github.reviews(REPO, pull);
    }

    // ── The lead example's script ────────────────────────────────────────────

    /** The reviewer finds the caller, and suspects the calendar as well. */
    protected ScriptedModel.Script reviewerSuspectsBothCallers() {
        return model.on(com.agenticsystemdesign.codereviewbot.gateway.Role.REVIEWER)
                .calls("find_references", "{\"path\":\"" + SEASON + "\",\"line\":7,\"name\":\"end\"}")
                .calls("report_findings", "{\"findings\":["
                        + finding("Rent is counted up to end(), so the season's last day is no longer charged.", RENT, 19)
                        + "," + finding("The calendar loops past end(), so it counts a day too many.", CALENDAR, 16) + "]}");
    }

    protected static String finding(String explanation, String evidence, int line) {
        return "{\"evidence\":[" + range(evidence, line) + "],\"path\":\"" + SEASON
                + "\",\"line\":10,\"explanation\":\"" + explanation + "\",\"severity\":\"HIGH\"}";
    }

    protected static String verdict(String verdict, String reason, String evidence, int line) {
        return "{\"evidence\":[" + range(evidence, line) + "],\"reason\":\"" + reason + "\",\"verdict\":\"" + verdict + "\"}";
    }

    private static String range(String path, int line) {
        return "{\"path\":\"" + path + "\",\"start_line\":" + line + ",\"end_line\":" + line + "}";
    }
}
