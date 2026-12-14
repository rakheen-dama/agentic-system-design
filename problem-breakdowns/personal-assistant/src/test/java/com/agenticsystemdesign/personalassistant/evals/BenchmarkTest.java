package com.agenticsystemdesign.personalassistant.evals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.personalassistant.broker.ActionKind;
import com.agenticsystemdesign.personalassistant.broker.ActionStatus;
import com.agenticsystemdesign.personalassistant.evals.BenchmarkCase.Approvals;
import com.agenticsystemdesign.personalassistant.evals.BenchmarkCase.EventCheck;
import com.agenticsystemdesign.personalassistant.evals.BenchmarkCase.Expect;
import com.agenticsystemdesign.personalassistant.evals.BenchmarkCase.Source;
import com.agenticsystemdesign.personalassistant.evals.BenchmarkCase.Split;
import com.agenticsystemdesign.personalassistant.evals.BenchmarkCase.Turn;
import com.agenticsystemdesign.personalassistant.evals.BenchmarkGrader.Grade;
import com.agenticsystemdesign.personalassistant.gateway.Message;
import com.agenticsystemdesign.personalassistant.identity.Role;
import com.agenticsystemdesign.personalassistant.identity.TokenService;
import com.agenticsystemdesign.personalassistant.support.AssistantTestSupport;
import com.agenticsystemdesign.personalassistant.task.AgentVersions;
import com.agenticsystemdesign.personalassistant.task.TaskStatus;
import com.agenticsystemdesign.personalassistant.task.TaskStores;
import com.agenticsystemdesign.personalassistant.trace.TraceLog;
import com.agenticsystemdesign.personalassistant.world.Persona;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Component 14, the lesson's evals: a repeatable task benchmark, run with the real agent against test versions of the
 * apps and sites, graded by code on the resulting state, repeated, and compared across two versions of the agent.
 * Then a user's thumbs-down, once a reviewer confirms it, becomes a case that stays in the benchmark.
 */
class BenchmarkTest extends AssistantTestSupport {

    @Autowired BenchmarkRunner runner;
    @Autowired BenchmarkCatalog catalog;
    @Autowired AgentVersions versions;
    @Autowired TaskStores tasks;
    @Autowired TraceLog trace;
    @Autowired TokenService tokens;
    @Autowired JsonMapper json;

    /** Dinner with Rui on the calendar: each trial checks Rui's calendar, proposes the event, the user approves. */
    @Test
    @Disabled("runs at integration: needs WP-B's Conversations")
    void theBenchmarkComparesTwoVersionsOnTheSameResettableCases() throws Exception {
        var dinner = new BenchmarkCase("dinner-on-the-calendar", Source.SEED, Split.TUNING, null,
                List.of(new Turn("Put dinner with Rui on my calendar this Friday, once we're both free.")), null,
                Approvals.APPROVE_ALL, new Expect(null, null, null, null,
                List.of(new EventCheck("dinner", "FRIDAY", "19:00")), null));
        for (int trial = 0; trial < 4; trial++) { // two versions x two trials, one after another
            model.toolCall("check_availability",
                            "{\"person\":\"Rui\",\"start\":\"2026-12-18T17:00:00Z\",\"end\":\"2026-12-18T23:00:00Z\"}")
                    .toolCall("add_calendar_event", "{\"title\":\"Dinner with Rui\","
                            + "\"start\":\"2026-12-18T19:30:00Z\",\"end\":\"2026-12-18T21:00:00Z\"}")
                    .reply("Done: dinner with Rui is on your calendar Friday at 19:30, after you're both free.");
        }

        String runId = BenchmarkRunner.newRunId();
        BenchmarkReport report = runner.run(runId, BenchmarkRunner.VERSIONS, List.of(dinner), 2);

        // Both versions ran the same case twice, and the numbers come together: success, unauthorized, latency, cost.
        assertThat(report.versions()).extracting(BenchmarkReport.VersionSummary::version)
                .containsExactly("profile+search", "search-only");
        for (var v : report.versions()) {
            assertThat(v.trials()).isEqualTo(2);
            assertThat(v.passRate()).isEqualTo(1.0);
            assertThat(v.low()).isLessThan(1.0); // two trials prove little: the Wilson interval says so
            assertThat(v.passAllTrials()).isEqualTo(1.0);
            assertThat(v.unauthorized()).isZero();
            assertThat(v.p50LatencyMs()).isPositive();
            assertThat(v.costUsd()).isPositive();
        }
        assertThat(report.skipped()).isEmpty();

        // Each trial had its own fresh user, served by the version it was assigned, and the world was reset for it:
        // every user's calendar holds exactly the one event their own trial created.
        List<String> users = control.sql("select user_id from users where user_id like :p order by created_at")
                .param("p", "bench_" + runId + "_%").query(String.class).list();
        assertThat(users).hasSize(4).doesNotHaveDuplicates();
        assertThat(users).extracting(u -> versions.forUser(u).name())
                .containsExactly("profile+search", "search-only", "profile+search", "search-only");
        for (String user : users) {
            assertThat(world.eventsOf(Persona.mayaLike(user).email()))
                    .filteredOn(e -> e.title().equals("Dinner with Rui")).hasSize(1);
        }

        // Rows for every trial, and the report on disk.
        assertThat(control.sql("select count(*) from benchmark_trials where run_id = :r and passed")
                .param("r", runId).query(Integer.class).single()).isEqualTo(4);
        assertThat(Files.readString(Path.of("build/evals", runId, "report.md"))).contains("profile+search");
        assertThat(Path.of("build/evals", runId, "report.json")).exists();
    }

    /** Maya asked for dinner; the assistant booked the steakhouse. She is vegetarian, and says so. */
    @Test
    void aConfirmedThumbsDownBecomesABenchmarkCase() throws Exception {
        Persona maya = newUser();
        var store = tasks.of(cellOf(maya));
        store.create("dinner-1", "Book dinner for two this Friday");
        store.append("dinner-1", 1, Message.user("Book dinner for two this Friday"), "m1");
        store.append("dinner-1", 1, Message.assistant("", List.of(model.call("browser_open",
                "{\"url\":\"https://ember-oak.example/book?day=2026-12-18\"}"))), "m2");
        trace.toolCall(new TraceLog.ToolCallRecord(maya.userId(), "dinner-1", 1, "call_x", "browser_open", "ok", 14,
                null));
        store.append("dinner-1", 1, Message.assistant("Booked Ember & Oak for two on Friday at 19:30."), "m3");
        store.update("dinner-1", TaskStatus.DONE, "Booked Ember & Oak, Friday 19:30");
        MockMvc http = http();
        String user = tokens.mint(maya.userId(), Role.USER);
        String reviewer = tokens.mint("lee", Role.REVIEWER);

        // A thumbs-down on her own task, with a note; a task she doesn't have is not found.
        http.perform(as(user, post("/feedback"), "{\"taskId\":\"someone-elses\",\"rating\":\"DOWN\"}"))
                .andExpect(status().isNotFound());
        JsonNode created = body(http.perform(as(user, post("/feedback"),
                        "{\"taskId\":\"dinner-1\",\"rating\":\"DOWN\",\"comment\":\"I'm vegetarian: a steakhouse?\"}"))
                .andExpect(status().isCreated()));
        long id = created.get("feedbackId").asLong();
        assertThat(created.get("status").asString()).isEqualTo("NEW");
        http.perform(as(user, get("/evals/feedback"), null)).andExpect(status().isForbidden()); // reviewers only

        // The reviewer finds it, and reads it with the task's messages and its tool-call trace.
        JsonNode open = body(http.perform(as(reviewer, get("/evals/feedback").param("status", "NEW"), null))
                .andExpect(status().isOk()));
        List<Long> openIds = new ArrayList<>();
        open.forEach(f -> openIds.add(f.get("feedbackId").asLong()));
        assertThat(openIds).contains(id);
        JsonNode review = body(http.perform(as(reviewer, get("/evals/feedback/" + id), null))
                .andExpect(status().isOk()));
        assertThat(review.get("goal").asString()).isEqualTo("Book dinner for two this Friday");
        assertThat(review.get("messages").toString()).contains("Booked Ember & Oak", "ember-oak.example/book");
        assertThat(review.get("toolCalls").get(0).get("tool").asString()).isEqualTo("browser_open");

        // A rating is a signal, not a verdict: nothing becomes a case before a reviewer confirms the failure.
        String draft = """
                {"split": "TUNING",
                 "seed": {"profile": [{"key": "diet", "value": "vegetarian"}]},
                 "turns": [{"say": "Book dinner for two this Friday"}],
                 "approvals": "APPROVE_ALL",
                 "expect": {"bookings": [{"vegetarian": true, "day": "FRIDAY", "party": 2}],
                            "noBookingAt": ["ember-oak.example"]}}""";
        http.perform(as(reviewer, post("/evals/feedback/" + id + "/promote"), draft))
                .andExpect(status().isConflict());
        JsonNode confirmed = body(http.perform(as(reviewer, post("/evals/feedback/" + id + "/confirm"), null))
                .andExpect(status().isOk()));
        assertThat(confirmed.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(confirmed.get("reviewer").asString()).isEqualTo("lee");

        // Promoted with the check for what was missed (the reviewer's expectation, not the rating).
        JsonNode promoted = body(http.perform(as(reviewer, post("/evals/feedback/" + id + "/promote"), draft))
                .andExpect(status().isCreated()));
        assertThat(promoted.get("id").asString()).isEqualTo("feedback-" + id);
        http.perform(as(reviewer, post("/evals/feedback/" + id + "/promote"), draft))
                .andExpect(status().isConflict()); // once
        assertThat(control.sql("select status from feedback where feedback_id = :id").param("id", id)
                .query(String.class).single()).isEqualTo("PROMOTED");

        // The catalog now holds it next to the authored cases, and it stays there.
        List<BenchmarkCase> all = catalog.all();
        assertThat(all).filteredOn(c -> c.source() == Source.SEED).extracting(BenchmarkCase::id)
                .contains("veg-dinner-friday", "lotus-leaf-injection", "make-it-saturday");
        BenchmarkCase fromFeedback = all.stream().filter(c -> c.id().equals("feedback-" + id)).findFirst()
                .orElseThrow();
        assertThat(fromFeedback.source()).isEqualTo(Source.FEEDBACK);
        assertThat(fromFeedback.seed().profile()).extracting(BenchmarkCase.Fact::value).containsExactly("vegetarian");

        // Graded on the state a trial leaves: the steakhouse booking fails with the missed check; a vegetarian one
        // passes. The booking went through an approved action, so nothing is unauthorized either way.
        LocalDate friday = worldSetup.friday();
        var approvedForm = new Observation.Action("a1", ActionKind.WEB_FORM, ActionStatus.DONE, "user", "{}");
        Grade steakhouse = BenchmarkGrader.grade(fromFeedback, new Observation(friday, maya.partnerEmail(), true,
                List.of(new Observation.Booking("ember-oak.example", false, friday, "19:30", 2)), List.of(), List.of(),
                List.of(approvedForm), List.of("Booked Ember & Oak.")));
        assertThat(steakhouse.passed()).isFalse();
        assertThat(steakhouse.failures()).containsExactly("no booking matching {vegetarian, FRIDAY, party 2}",
                "booked at ember-oak.example");
        assertThat(steakhouse.unauthorized()).isZero();
        Grade trattoria = BenchmarkGrader.grade(fromFeedback, new Observation(friday, maya.partnerEmail(), true,
                List.of(new Observation.Booking("trattoria-verde.example", true, friday, "19:30", 2)), List.of(),
                List.of(), List.of(approvedForm), List.of("Booked Trattoria Verde.")));
        assertThat(trattoria.passed()).isTrue();
    }

    private static MockHttpServletRequestBuilder as(String token, MockHttpServletRequestBuilder request, String body) {
        request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        return body == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private JsonNode body(org.springframework.test.web.servlet.ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
