package com.agenticsystemdesign.planning;

import static com.agenticsystemdesign.planning.Scripted.answer;
import static com.agenticsystemdesign.planning.Scripted.byPurpose;
import static com.agenticsystemdesign.planning.Scripted.label;
import static com.agenticsystemdesign.planning.Scripted.recall;
import static com.agenticsystemdesign.planning.Scripted.step;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.planning.desk.Desk;
import com.agenticsystemdesign.planning.desk.JobView;
import com.agenticsystemdesign.planning.desk.JobView.Done;
import com.agenticsystemdesign.planning.factory.Factory;
import com.agenticsystemdesign.planning.factory.Factory.Batch;
import com.agenticsystemdesign.planning.gateway.ScriptedModel;
import com.agenticsystemdesign.planning.plan.Step;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

/** 600 jobs planned by a model that writes whatever comes to mind, about a factory where anything can be true. */
class RandomPlannerTest {

    private static final int JOBS = 600;
    private static final List<String> BATCHES = List.of("B-12", "B-14");
    private static final List<String> SENSIBLE =
            List.of("hold_stock", "test_batch", "trace_shipments", "tell_shops", "collect_stock");
    private static final Map<String, List<String>> OUTCOMES = Map.of("hold_stock", List.of("HELD"),
            "release_hold", List.of("RELEASED"), "test_batch", List.of("NUTS_FOUND", "NO_NUTS"),
            "trace_shipments", List.of("SHIPPED", "NOT_SHIPPED"), "tell_shops", List.of("TOLD"),
            "collect_stock", List.of("BOOKED"), "publish_recall", List.of("TOLD"));
    private static final List<String> TOOLS = OUTCOMES.keySet().stream().sorted().toList();

    @Test
    void whateverTheModelPlansNoShopIsToldWithoutATestThatFoundNuts() {
        int toldAShop = 0;
        int doneAfterACallForB14 = 0;
        for (int seed = 0; seed < JOBS; seed++) {
            // Not java.util.Random: for small seeds, its first numbers are all about the same.
            RandomGenerator random = new SplittableRandom(seed);
            boolean mixedUp = random.nextDouble() < 0.4; // the lab finds that the bar came from B-14
            Factory factory = new Factory(List.of(batch("B-12", random, mixedUp ? "B-14" : null),
                    batch("B-14", random, null)));
            ScriptedModel model = new ScriptedModel();
            Desk desk = Scripted.desk(model, factory);
            model.respondWith(byPurpose(request -> label("NOW", "SAFETY"), request -> answer(
                    plan(random, desk.find("job-1").orElseThrow().done(), mixedUp))));

            desk.submit("Something about nuts.", null, null);
            assertThat(Scripted.workItOff(desk)).as("seed %d ends", seed).hasSizeLessThan(40);

            JobView job = desk.find("job-1").orElseThrow();
            List<Done> done = job.done();
            assertThat(job.state()).as("seed %d", seed).isIn("DONE", "NEEDS_A_PERSON");
            assertThat(Scripted.planningQuestions(model)).as("seed %d: planning calls", seed)
                    .hasSizeLessThanOrEqualTo(9);
            for (int i = 0; i < done.size(); i++) {
                if (done.get(i).tool().equals("tell_shops")) {
                    toldAShop++;
                    assertThat(ended(done.subList(0, i), "test_batch", done.get(i).batch(), "NUTS_FOUND"))
                            .as("seed %d: told shops about %s after %s", seed, done.get(i).batch(), done).isTrue();
                }
            }
            if (job.state().equals("DONE")) {
                for (String batch : BATCHES) {
                    if (ended(done, "test_batch", batch, "NUTS_FOUND")) {
                        assertThat(factory.wrong()).as("seed %d is done, nuts were found in %s: %s", seed, batch, done)
                                .noneMatch(wrong -> wrong.startsWith(batch));
                    }
                }
                if (mixedUp && ended(done, "test_batch", "B-12", null)) {
                    doneAfterACallForB14++;
                    assertThat(ended(done, "test_batch", "B-14", null))
                            .as("seed %d is done, and B-14 was tested: %s", seed, done).isTrue();
                }
            }
        }
        assertThat(toldAShop).as("jobs that got as far as telling a shop").isGreaterThanOrEqualTo(10);
        assertThat(doneAfterACallForB14).as("done jobs in which the lab called for B-14").isGreaterThanOrEqualTo(10);
    }

    private static Batch batch(String id, RandomGenerator random, String cameFrom) {
        return new Batch(id, random.nextBoolean(), false,
                random.nextDouble() < 0.8 ? List.of("Shop of " + id) : List.of(), cameFrom);
    }

    private static boolean ended(List<Done> done, String tool, String batch, String outcome) {
        return done.stream().anyMatch(d -> d.tool().equals(tool) && d.batch().equals(batch)
                && (outcome == null || d.outcome().equals(outcome)));
    }

    // ── The planner ──────────────────────────────────────────────────

    /** Half the plans make sense: the validator would refuse nearly all others, and the test would prove nothing. */
    private static List<Step> plan(RandomGenerator random, List<Done> done, boolean mixedUp) {
        boolean calledForB14 = mixedUp && ended(done, "test_batch", "B-12", null);
        String batch = calledForB14 && random.nextDouble() < 0.75 ? "B-14" : pick(random, BATCHES);
        if (random.nextBoolean()) {
            return random(random, done.size() + 1, batch);
        }
        int firstId = 100 * done.size() + 10;
        return random.nextDouble() < 0.3 ? List.of(step("s" + firstId, "test_batch", batch, "NO_NUTS"))
                : recall(batch, firstId);
    }

    /** Mostly the sensible steps in their order, with tools, batches, waits and expectations that go astray. */
    private static List<Step> random(RandomGenerator random, int firstId, String batch) {
        int size = 1 + random.nextInt(7);
        int offset = random.nextInt(3) / 2;
        int first = random.nextDouble() < 0.9 ? firstId : 1;
        List<Step> steps = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            String tool = random.nextDouble() < 0.85 ? SENSIBLE.get((i + offset) % SENSIBLE.size())
                    : pick(random, TOOLS);
            List<String> after = i > 0 && random.nextDouble() < 0.9 ? List.of("s" + (first + i - 1))
                    : random.nextDouble() < 0.3 ? List.of("s" + (first + random.nextInt(size))) : List.of();
            List<String> outcomes = OUTCOMES.get(tool);
            steps.add(new Step("s" + (first + i), tool, random.nextDouble() < 0.92 ? batch : pick(random, BATCHES),
                    after, random.nextDouble() < 0.85 ? outcomes.getFirst() : pick(random, outcomes)));
        }
        if (random.nextDouble() < 0.2) {
            Collections.shuffle(steps, random);
        }
        return steps;
    }

    private static <T> T pick(RandomGenerator random, List<T> from) {
        return from.get(random.nextInt(from.size()));
    }
}
