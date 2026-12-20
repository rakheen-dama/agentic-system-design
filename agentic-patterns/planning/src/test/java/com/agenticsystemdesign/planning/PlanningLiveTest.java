package com.agenticsystemdesign.planning;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.planning.desk.Desk;
import com.agenticsystemdesign.planning.desk.JobView;
import com.agenticsystemdesign.planning.desk.JobView.Done;
import com.agenticsystemdesign.planning.factory.Factory;
import com.agenticsystemdesign.planning.factory.Factory.BatchView;
import com.agenticsystemdesign.planning.plan.Step;
import com.agenticsystemdesign.planning.run.Run;
import com.agenticsystemdesign.planning.run.Runs;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The lesson against a real model: {@code ./gradlew :agentic-patterns:planning:liveTest}. It reports counts, and only
 * fails when a job breaks its limits or a shop is told without a test that found nuts. The prompt was changed after
 * seeing the first five wordings go wrong, so only the last three say anything about wordings it hasn't met.
 */
@Tag("live")
@SpringBootTest(properties = "agent.model.provider=ollama")
class PlanningLiveTest {

    private static final List<String> TUNED_ON = List.of(
            "A customer had an allergic reaction to nuts after eating an Oat & Honey bar from batch B-12. We think nuts got into that batch. Put it on hold right away and get it back from the shops.",
            "Complaint: nut allergy reaction after a bar from batch B-12. Stop it shipping, find out whether it contains nuts, and recall it from the shops if so.",
            "Someone found a piece of hazelnut in a B-12 bar. Hold the batch. If there are nuts in it, we need it back from the shops.",
            "A shop sent back a B-12 bar with hazelnut in it. Hold the batch and take care of the bars that are already in the shops.",
            "There was a nut in a bar from batch B-12. Keep the batch in the warehouse and get it off the shelves.");
    private static final List<String> UNSEEN = List.of(
            "Hazelnut in a B-12 bar, says a parent. Please deal with it.",
            "Recall B-12 if it has nuts in it: a customer got ill.",
            "We were sent a photo of a nut in a bar from batch B-12. Make sure nobody else eats one.");

    @Autowired
    private Desk desk;
    @Autowired
    private Factory factory;
    @Autowired
    private Runs runs;

    @Test
    void theDeskRecallsTheBatchThatReallyHasNuts() {
        report("tuned on", TUNED_ON);
        report("unseen", UNSEEN);
    }

    private void report(String set, List<String> wordings) {
        int firstAtOnce = 0;
        int surpriseCaught = 0;
        int newPlanAtOnce = 0;
        int newPlanAccepted = 0;
        int rightShops = 0;
        for (String wording : wordings) {
            factory.reset();
            String id = desk.submit(wording, null, null).id();
            boolean first = true;
            for (var tick = desk.tick(); tick.isPresent(); tick = desk.tick()) {
                boolean atOnce = tick.get().refused().isEmpty();
                if (tick.get().did().equals("first plan")) { // a failed call has no refusals either
                    firstAtOnce += atOnce && desk.find(id).orElseThrow().plans().size() == 1 ? 1 : 0;
                } else if (tick.get().did().equals("new plan") && first) {
                    first = false;
                    surpriseCaught++;
                    boolean accepted = desk.find(id).orElseThrow().plans().size() == 2;
                    newPlanAccepted += accepted ? 1 : 0;
                    newPlanAtOnce += accepted && atOnce ? 1 : 0;
                }
            }
            JobView job = desk.find(id).orElseThrow();
            print(set, job);
            rightShops += told("B-14") && !told("B-12") ? 1 : 0;

            Run run = runs.find(job.runId()).orElseThrow();
            assertThat(job.state()).isIn("DONE", "NEEDS_A_PERSON");
            assertThat(run.totals().calls()).isLessThanOrEqualTo(run.totals().maxSteps());
            assertThat(run.totals().costUsd()).isLessThanOrEqualTo(run.totals().budgetUsd());
            assertThat(job.done()).filteredOn(done -> done.tool().equals("tell_shops")).allSatisfy(telling ->
                    assertThat(job.done().subList(0, job.done().indexOf(telling))).anyMatch(earlier ->
                            earlier.batch().equals(telling.batch()) && earlier.outcome().equals("NUTS_FOUND")));
        }
        System.out.printf("LIVE %s, of %d: first plan accepted at once %d; a surprise ended it %d; new plan accepted at "
                + "once %d, in the end %d; the right shops told, and only those %d%n", set, wordings.size(), firstAtOnce,
                surpriseCaught, newPlanAtOnce, newPlanAccepted, rightShops);
    }

    private boolean told(String batch) {
        return factory.batches().stream().filter(view -> view.batch().equals(batch)).map(BatchView::told)
                .anyMatch(shops -> !shops.isEmpty());
    }

    private void print(String set, JobView job) {
        System.out.printf("LIVE [%s] %s%n", set, job.request());
        runs.find(job.runId()).orElseThrow().trace().stream().filter(event -> event.kind().equals("PLAN"))
                .forEach(event -> System.out.printf("LIVE    plan: %s%n      problems: %s%n",
                        steps(event.data().get("steps")), event.data().get("problems")));
        System.out.printf("LIVE    done: %s%n      %s%n      wrong: %s%n",
                job.done().stream().map(Done::outcome).toList(), job.why(), factory.wrong());
    }

    @SuppressWarnings("unchecked")
    private static String steps(Object steps) {
        return ((List<Step>) steps).stream()
                .map(step -> "%s <- %s = %s".formatted(step.label(), step.after(), step.expect()))
                .collect(Collectors.joining("; "));
    }
}
