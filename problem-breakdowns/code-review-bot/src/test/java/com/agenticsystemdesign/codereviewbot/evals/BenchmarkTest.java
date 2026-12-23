package com.agenticsystemdesign.codereviewbot.evals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.codereviewbot.gateway.ModelRequest;
import com.agenticsystemdesign.codereviewbot.gateway.Role;
import com.agenticsystemdesign.codereviewbot.gateway.ScriptedModel;
import com.agenticsystemdesign.codereviewbot.support.ReviewTestSupport;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Is the bot any good? The same reviews, on pull requests whose bugs we know. */
class BenchmarkTest extends ReviewTestSupport {

    private static final String ARREARS = "src/main/java/lane/marrow/rent/Arrears.java";

    @Autowired EvalRuns runs;

    @Test
    void aRunShowsWhatTheVerifierRemovesAndLeavesTheUnforeseenToAPerson() {
        // finds the season bug, invents one in a clean change, and says nothing about the other four
        for (int i = 0; i < 30; i++) {
            model.on(Role.REVIEWER).answers(request -> reviewer(request));
            model.on(Role.VERIFIER).answers(request -> ScriptedModel.toolCalls(model.call("give_verdict",
                    says(request, ARREARS) ? verdict("SUPPORTED", "Looks wrong.", ARREARS, 10)
                            : verdict("SUPPORTED", "It is a day short.", RENT, 19))));
        }

        String run = runs.start("TUNING", List.of("scripted"), 1, new BigDecimal("1"));
        await().atMost(Duration.ofSeconds(60)).until(() -> runs.report(run).status().equals("DONE"));

        EvalRuns.Report report = runs.report(run);
        assertThat(report.stopped()).isNull();   // a small cap makes smaller batches, not a shorter run
        assertThat(report.versions().getFirst().trials()).isEqualTo(6);
        var score = report.versions().getFirst().afterVerification();
        assertThat(score.recall()).isEqualTo(new Share(1, 4));
        assertThat(score.quietWhenClean()).isEqualTo(new Share(1, 2));
        assertThat(score.precision()).isEqualTo(new Share(1, 2));       // nobody has judged the second one yet
        assertThat(score.bestPrecision()).isEqualTo(new Share(2, 2));
        assertThat(report.needsAPerson()).singleElement().satisfies(u -> {
            assertThat(u.caseId()).isEqualTo("arrears-stream");
            runs.judge(u.reviewId(), u.finding(), false, "lee", "same condition, reversed");
        });
        assertThat(runs.report(run).needsAPerson()).isEmpty();
        assertThat(runs.report(run).versions().getFirst().afterVerification().bestPrecision()).isEqualTo(new Share(1, 2));

        // the answers never reached the model, and nothing was posted
        assertThat(model.received()).noneMatch(r -> r.text().contains("every rent is a day short"));
        assertThat(jdbc.sql("select count(*) from publications p join eval_trials t on t.review_id = p.review_id")
                .query(Integer.class).single()).isZero();
    }

    private com.agenticsystemdesign.codereviewbot.gateway.ModelResponse reviewer(ModelRequest request) {
        if (says(request, "MODIFY " + SEASON)) {
            boolean looked = request.messages().size() > 2;
            return ScriptedModel.toolCalls(looked
                    ? model.call("report_findings", "{\"findings\":[" + finding("Rent is a day short.", RENT, 19) + "]}")
                    : model.call("read_file", "{\"path\":\"" + RENT + "\"}"));
        }
        return ScriptedModel.toolCalls(model.call("report_findings", says(request, "MODIFY " + ARREARS)
                ? "{\"findings\":[" + finding("Wrong day.", ARREARS, 10).replace(SEASON, ARREARS) + "]}"
                : "{\"findings\":[]}"));
    }

    private static boolean says(ModelRequest request, String text) {
        return request.messages().stream().anyMatch(m -> m.content().contains(text));
    }
}
