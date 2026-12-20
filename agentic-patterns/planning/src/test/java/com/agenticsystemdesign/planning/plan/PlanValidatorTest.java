package com.agenticsystemdesign.planning.plan;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.planning.desk.Job;
import com.agenticsystemdesign.planning.desk.Labels;
import com.agenticsystemdesign.planning.desk.Labels.Impact;
import com.agenticsystemdesign.planning.desk.Labels.Urgency;
import com.agenticsystemdesign.planning.factory.Factory;
import com.agenticsystemdesign.planning.factory.FactoryTools;
import com.agenticsystemdesign.planning.plan.PlanValidator.Accepted;
import com.agenticsystemdesign.planning.plan.PlanValidator.Rejected;
import com.agenticsystemdesign.planning.plan.Tool.Due;
import com.agenticsystemdesign.planning.plan.Tool.Result;
import com.agenticsystemdesign.planning.planner.Planner.Round;
import com.agenticsystemdesign.planning.run.Run;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What the validator asks of a plan, before anyone acts on it. */
class PlanValidatorTest {

    private final PlanValidator validator = new PlanValidator(FactoryTools.of(new Factory()));

    @Test
    void noStepActsOnSomethingNobodyHasCheckedYet() {
        Step hold = step("s1", "hold_stock", "HELD");
        Step test = step("s2", "test_batch", "NUTS_FOUND", "s1");
        Step trace = step("s3", "trace_shipments", "SHIPPED", "s2");
        Step tell = step("s4", "tell_shops", "TOLD", "s3");
        Step collect = step("s5", "collect_stock", "BOOKED", "s4");
        assertAccepted(List.of(hold, test, trace, tell, collect), List.of());

        // Nobody looked, the plan itself expects nothing, it looked at another batch, or it doesn't wait for the test.
        String unfounded = "s4: tell_shops of B-12 needs an earlier step, test_batch of B-12, "
                + "that is expected to end in NUTS_FOUND";
        assertRefused(List.of(hold, step("s3", "trace_shipments", "SHIPPED", "s1"), tell, collect), List.of(),
                unfounded);
        assertRefused(List.of(hold, step("s2", "test_batch", "NO_NUTS", "s1"), trace, tell, collect), List.of(),
                unfounded);
        assertRefused(List.of(hold, new Step("s2", "test_batch", "B-10", List.of("s1"), "NUTS_FOUND"), trace, tell,
                collect), List.of(), unfounded,
                "the plan stops too early: hold_stock of B-10 must be done if test_batch of B-10 ends in NUTS_FOUND",
                "the plan stops too early: trace_shipments of B-10 must be done if test_batch of B-10 ends in NUTS_FOUND");
        assertRefused(List.of(hold, test, step("s3", "trace_shipments", "SHIPPED", "s1"), tell, collect), List.of(),
                unfounded);
        assertRefused(List.of(hold, test, trace, step("s5", "collect_stock", "BOOKED", "s3"),
                step("s4", "tell_shops", "TOLD", "s5")), List.of(), "s5: collect_stock of B-12 needs an earlier step, "
                + "tell_shops of B-12, that is expected to end in TOLD");
        assertRefused(List.of(step("s1", "release_hold", "RELEASED")), List.of(),
                "s1: release_hold of B-12 needs an earlier step, test_batch of B-12, that is expected to end in NO_NUTS");

        // Once a test is done, its real outcome decides, whatever the plan thought of it.
        List<Step> afterTheTest = List.of(step("s3", "trace_shipments", "SHIPPED"), tell, collect);
        assertAccepted(afterTheTest, List.of(done(hold, "HELD"), done(test, "NUTS_FOUND")));
        assertRefused(afterTheTest, List.of(done(hold, "HELD"), done(test, "NO_NUTS")),
                "s4: tell_shops is not possible for B-12, because test_batch of B-12 ended in NO_NUTS");
        assertRefused(List.of(step("s6", "test_batch", "NUTS_FOUND"), step("s7", "trace_shipments", "NOT_SHIPPED")),
                List.of(done(hold, "HELD"), done(test, "NO_NUTS")), "s6: test_batch of B-12 is already done, in s2");
    }

    @Test
    void aPlanThatStopsBeforeTheEndIsRefused() {
        Step hold = step("s1", "hold_stock", "HELD");
        Step test = step("s2", "test_batch", "NUTS_FOUND", "s1");
        Step trace = step("s3", "trace_shipments", "SHIPPED", "s2");
        Step tell = step("s4", "tell_shops", "TOLD", "s3");
        assertRefused(List.of(hold, test, trace), List.of(), "the plan stops too early: tell_shops of B-12 must "
                + "be done if test_batch of B-12 ends in NUTS_FOUND and trace_shipments of B-12 ends in SHIPPED");
        assertRefused(List.of(hold, test, trace, tell), List.of(),
                "the plan stops too early: collect_stock of B-12 must be done if tell_shops of B-12 ends in TOLD");
        assertRefused(List.of(), List.of(), "the plan has no steps");
        assertRefused(List.of(), List.of(done(hold, "HELD"), done(test, "NUTS_FOUND")),
                "the plan stops too early: trace_shipments of B-12 must be done if test_batch of B-12 ends in NUTS_FOUND");

        // A result can call for something itself: the lab says that the bar came from B-14.
        Step cleanTest = step("s1", "test_batch", "NO_NUTS");
        Result callsForB14 = new Result("NO_NUTS", "Look at B-14.", List.of(), new Due("test_batch", "B-14"));
        List<Finished> finished = List.of(new Finished(cleanTest, callsForB14));
        String ignored = "the plan stops too early: test_batch of B-14 must be done, because s1 found that it is the "
                + "batch to check";
        Step testB14 = new Step("s3", "test_batch", "B-14", List.of(), "NO_NUTS");
        assertRefused(List.of(), finished, ignored);
        assertRefused(List.of(step("s2", "release_hold", "RELEASED")), finished, ignored);
        assertAccepted(List.of(testB14), finished);
        // The call stands until it is met, also when the steps after it brought surprises of their own.
        assertRefused(List.of(), List.of(finished.getFirst(),
                done(step("s2", "trace_shipments", "NOT_SHIPPED"), "SHIPPED")), ignored);

        // Such a call ends the plan even when the outcome is the one it counted on.
        Job job = new Job("job", "Is B-12 clean?", null, new Labels(Urgency.NOW, Impact.SAFETY), new Run("r", 1, 1), 2);
        job.adopt(round(List.of(cleanTest, step("s2", "release_hold", "RELEASED", "s1")), List.of()));
        job.finish(callsForB14);
        assertThat(job.state()).isEqualTo(new Job.NeedsPlan("s1 found that B-14 is the batch to check"));

        // Unless the plan has that step already.
        Job prepared = new Job("job", "Are they clean?", null, new Labels(Urgency.NOW, Impact.SAFETY), new Run("r", 1, 1), 2);
        prepared.adopt(round(List.of(cleanTest, testB14), List.of()));
        prepared.finish(callsForB14);
        assertThat(prepared.state()).isInstanceOfSatisfying(Job.Working.class,
                working -> assertThat(working.toCome().next()).isEqualTo(testB14));
    }

    private Round round(List<Step> steps, List<Finished> finished) {
        return new Round(((Accepted) validator.check(steps, finished)).plan(), "", "model", List.of());
    }

    private void assertAccepted(List<Step> steps, List<Finished> finished) {
        assertThat(validator.check(steps, finished)).isInstanceOfSatisfying(Accepted.class,
                accepted -> assertThat(accepted.plan().steps()).isEqualTo(steps));
    }

    /** Refused for these reasons and no other, so a test can't pass because of some other rule. */
    private void assertRefused(List<Step> steps, List<Finished> finished, String... problems) {
        assertThat(validator.check(steps, finished)).isEqualTo(new Rejected(List.of(problems)));
    }

    private static Finished done(Step step, String outcome) {
        return new Finished(step, new Result(outcome, ""));
    }

    private static Step step(String id, String tool, String expect, String... after) {
        return new Step(id, tool, "B-12", List.of(after), expect);
    }
}
