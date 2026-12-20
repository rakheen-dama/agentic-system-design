package com.agenticsystemdesign.planning;

import static com.agenticsystemdesign.planning.Scripted.answer;
import static com.agenticsystemdesign.planning.Scripted.label;
import static com.agenticsystemdesign.planning.Scripted.recall;
import static com.agenticsystemdesign.planning.Scripted.step;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.agenticsystemdesign.planning.desk.Desk;
import com.agenticsystemdesign.planning.desk.JobView;
import com.agenticsystemdesign.planning.desk.Tick;
import com.agenticsystemdesign.planning.factory.Factory;
import com.agenticsystemdesign.planning.factory.FactoryTools;
import com.agenticsystemdesign.planning.gateway.ScriptedModel;
import com.agenticsystemdesign.planning.plan.PlanValidator;
import com.agenticsystemdesign.planning.plan.PlanValidator.Rejected;
import com.agenticsystemdesign.planning.plan.Step;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Malformed plans and answers: each would confuse a rule that the lesson's tests rely on. */
class PlanEdgesTest {

    private final ScriptedModel model = new ScriptedModel();
    private final Desk desk = Scripted.desk(model, new Factory());

    @Test
    void aMalformedPlanIsRefusedWithEveryReasonAtOnce() {
        assertThat(problems(List.of(
                step("s1", "test_batch", "s2", "NO_NUTS"),
                step("s2", "test_batch", "B-12", "TOLD", "s2"),
                step("s3", "test_batch", "B-12", "NO_NUTS", "s9"),
                step("s3", "trace_shipments", "B-12", "SHIPPED")))).containsExactly(
                "s3: this id is used twice",
                "s1: s2 is not a batch",
                "s2: test_batch can't end in TOLD; it ends in NUTS_FOUND or NO_NUTS",
                "s2: waits for itself",
                "s3: test_batch of B-12 is already in the plan, as s2",
                "s3: waits for s9, which is not in the plan");

        List<Step> nine = IntStream.rangeClosed(1, 9).mapToObj(i -> step("s" + i, "test_batch", "B-" + i, "NO_NUTS"))
                .toList();
        assertThat(problems(nine)).containsExactly("the plan has 9 steps; at most 8 are allowed");
    }

    private static List<String> problems(List<Step> plan) {
        return ((Rejected) new PlanValidator(FactoryTools.of(new Factory())).check(plan, List.of())).problems();
    }

    @Test
    void anUnreadableAnswerUsesUpATry() {
        model.enqueueReply(label("NOW", "SAFETY")).enqueueReply("{\"goal\": \"cut off in the mid")
                .enqueueReply("{\"goal\": \"no steps\"}").enqueueReply("{\"goal\": \"\", \"steps\": [null]}");
        String job = desk.submit("Nuts in B-14!", null, null).id();

        Tick planning = desk.tick().orElseThrow();

        assertThat(planning.refused()).hasSize(3)
                .allSatisfy(problems -> assertThat(problems).containsExactly("the answer was not a plan in JSON"));
        assertThat(desk.find(job).orElseThrow().state()).isEqualTo("NEEDS_A_PERSON");
        assertThat(model.received()).as("one label, three tries").hasSize(4);
    }

    @Test
    void nothingLeftToDoIsAPlanToo() {
        // The batch has nuts in it, but it never left the warehouse: once it is held, nobody has to be told.
        Factory factory = new Factory(List.of(new Factory.Batch("B-14", true, false, List.of(), null)));
        Desk warehouse = Scripted.desk(model, factory);
        model.enqueueReply(label("NOW", "SAFETY")).enqueueReply(answer(recall("B-14", 1)))
                .enqueueReply(answer(List.of()));

        warehouse.submit("Nuts in B-14!", null, null);
        Scripted.workItOff(warehouse);

        JobView job = warehouse.find("job-1").orElseThrow();
        assertThat(job.state()).isEqualTo("DONE");
        assertThat(job.done()).extracting(JobView.Done::outcome).containsExactly("HELD", "NUTS_FOUND", "NOT_SHIPPED");
        assertThat(factory.wrong()).isEmpty();
    }

    @Test
    void theThirdSurpriseEndsTheJobWithAPerson() {
        // Every one of these counts on the wrong outcome. A fourth plan is there, and nobody may ask for it.
        model.enqueueReply(label("NOW", "SAFETY"))
                .enqueueReply(answer(List.of(step("s1", "trace_shipments", "B-07", "NOT_SHIPPED"))))
                .enqueueReply(answer(List.of(step("s2", "trace_shipments", "B-09", "SHIPPED"))))
                .enqueueReply(answer(List.of(step("s3", "trace_shipments", "B-10", "SHIPPED"))))
                .enqueueReply(answer(List.of(step("s4", "trace_shipments", "B-14", "SHIPPED"))));

        String id = desk.submit("Where is everything?", null, null).id();
        Scripted.workItOff(desk);

        JobView job = desk.find(id).orElseThrow();
        assertThat(job.state()).isEqualTo("NEEDS_A_PERSON");
        assertThat(job.plans()).hasSize(3);
        assertThat(job.done()).extracting(JobView.Done::id).containsExactly("s1", "s2", "s3");
    }

    @Test
    void theReportDoesNotCallAStepUndoneThatALaterPlanDid() {
        model.enqueueReply(label("NOW", "SAFETY")).enqueueReply(answer(List.of(step("s1", "hold_stock", "B-14", "HELD"),
                        step("s2", "trace_shipments", "B-14", "NOT_SHIPPED", "s1"),
                        step("s3", "test_batch", "B-14", "NUTS_FOUND", "s2"))))
                .enqueueReply(answer(List.of(step("s4", "test_batch", "B-14", "NUTS_FOUND"),
                        step("s5", "tell_shops", "B-14", "TOLD", "s4"),
                        step("s6", "collect_stock", "B-14", "BOOKED", "s5"))));

        String id = desk.submit("Nuts in B-14!", null, null).id();
        Scripted.workItOff(desk);

        JobView job = desk.find(id).orElseThrow();
        assertThat(job.state()).isEqualTo("DONE");
        assertThat(job.plans().getFirst().dropped()).extracting(Step::id).containsExactly("s3");
        assertThat(job.report()).contains("- s4 test_batch B-14").doesNotContain("never done");
    }

    @Test
    void theShopsToTellAreThoseOfTheSameBatch() {
        Factory factory = new Factory();
        List<Step> recall = recall("B-14", 1);
        List<Step> twoTraces = List.of(recall.get(0), recall.get(1), recall.get(2),
                step("s9", "trace_shipments", "B-12", "SHIPPED", "s3"),
                step("s4", "tell_shops", "B-14", "TOLD", "s3", "s9"), recall.get(4));
        model.enqueueReply(label("NOW", "SAFETY"));

        Desk two = Scripted.desk(model, factory);
        two.submit("Nuts in B-14! And where did B-12 go?", twoTraces, null);
        Scripted.workItOff(two);

        assertThat(factory.batches().getLast().told()).containsExactly("Station Kiosk", "Harbour Deli");
        assertThat(factory.batches().getLast().vans()).containsExactly("Station Kiosk", "Harbour Deli");
    }

    @Test
    void aDeskThatMayNotAskForAPlanHandsTheJobOver() {
        Desk noTries = Scripted.desk(model, new Factory(), 0);
        model.enqueueReply(label("NOW", "SAFETY"));
        String id = noTries.submit("Nuts in B-14!", null, null).id();

        Scripted.workItOff(noTries);

        assertThat(noTries.find(id).orElseThrow().state()).isEqualTo("NEEDS_A_PERSON");
        for (int[] bad : new int[][] {{1, 2, 0}, {-1, 2, 3}, {1, -1, 3}}) {
            assertThatIllegalArgumentException().as("the app doesn't start with %s", Arrays.toString(bad))
                    .isThrownBy(() -> new DeskConfig.DeskProperties(bad[0], bad[1], bad[2]));
        }
    }

    @Test
    void aStepIdOfMoreThanNineDigitsIsRefused() {
        String huge = "s" + "9".repeat(1_000_000);
        for (String id : List.of("s1234567890", huge, "s-1", "S1", "")) {
            assertThat(problems(List.of(new Step(id, "test_batch", "B-12", List.of(), "NO_NUTS"))))
                    .as("id of %d characters", id.length()).hasSize(1).first().asString()
                    .endsWith(": an id is s and a number of at most nine digits, such as s1")
                    .hasSizeLessThan(100);
        }
        // So the next id a job suggests is counted from ids of nine digits at most.
        model.enqueueReply(label("NOW", "SAFETY"));
        String id = desk.submit("Nuts in B-12!", List.of(new Step(huge, "test_batch", "B-12", List.of(), "NUTS_FOUND")),
                null).id();
        desk.tick();
        assertThat(desk.find(id).orElseThrow().plans()).as("the supplied plan was refused").isEmpty();
    }

    @Test
    void aStepIdOfAnyLengthIsCountedPast() {
        // A supplied plan may number its steps as it likes. The new plan's ids start above every one of them.
        List<Step> high = recall("B-12", 999_999);
        model.enqueueReply(label("NOW", "SAFETY"));
        model.respondWith(request -> {
            Matcher from = Pattern.compile("with ids from s(\\d+)").matcher(request.messages().getLast().content());
            return ScriptedModel.reply(from.find() ? answer(recall("B-14", Integer.parseInt(from.group(1)))) : "");
        });

        String id = desk.submit("Nuts in B-12!", high, null).id();
        Scripted.workItOff(desk);

        JobView job = desk.find(id).orElseThrow();
        assertThat(job.state()).isEqualTo("DONE");
        assertThat(job.done().getLast().id()).isEqualTo("s1000008");
    }

    @Test
    void aBatchThatDoesNotExistIsASurpriseAndNotACrash() {
        model.enqueueReply(label("NOW", "SAFETY")).enqueueReply(answer(recall("B-99", 1)));
        model.respondWith(Scripted::down);

        String job = desk.submit("Nuts in B-99!", null, null).id();
        Scripted.workItOff(desk);

        assertThat(desk.find(job).orElseThrow().why())
                .contains("s1 was expected to end in HELD, but ended in UNKNOWN_BATCH");
    }
}
