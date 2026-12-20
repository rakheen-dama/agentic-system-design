package com.agenticsystemdesign.planning;

import static com.agenticsystemdesign.planning.Scripted.answer;
import static com.agenticsystemdesign.planning.Scripted.byPurpose;
import static com.agenticsystemdesign.planning.Scripted.label;
import static com.agenticsystemdesign.planning.Scripted.recall;
import static com.agenticsystemdesign.planning.Scripted.step;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.planning.desk.Desk;
import com.agenticsystemdesign.planning.desk.Labels;
import com.agenticsystemdesign.planning.desk.Labels.Impact;
import com.agenticsystemdesign.planning.desk.Labels.Urgency;
import com.agenticsystemdesign.planning.desk.Tick;
import com.agenticsystemdesign.planning.factory.Factory;
import com.agenticsystemdesign.planning.gateway.ScriptedModel;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Several jobs, one desk. */
class DeskOrderTest {

    @Test
    void theMorePressingJobOvertakesBetweenTwoSteps() {
        ScriptedModel model = new ScriptedModel();
        Factory factory = new Factory();
        Desk desk = Scripted.desk(model, factory);
        model.respondWith(byPurpose(
                request -> request.messages().getLast().content().contains("B-14") ? label("NOW", "SAFETY")
                        : label("THIS_WEEK", "BUSINESS"),
                request -> request.messages().getLast().content().contains("B-14") ? answer(recall("B-14", 1))
                        : answer(List.of(step("s1", "test_batch", "B-09", "NO_NUTS"),
                                step("s2", "release_hold", "B-09", "RELEASED", "s1")))));

        assertThat(heldBatches(factory)).containsExactly("B-09");
        String quiet = desk.submit("B-09 can ship again if it's free of nuts.", null, null).id();
        desk.tick(); // its plan
        desk.tick(); // its first step
        String recall = desk.submit("Nuts in a B-14 bar!", null, null).id();
        List<Tick> ticks = Scripted.workItOff(desk);

        // 5 points against 10. At the sixth tick the quiet job has waited 5, it came first, and so it gets a turn.
        assertThat(ticks).extracting(Tick::job)
                .containsExactly(recall, recall, recall, recall, recall, quiet, recall);
        assertThat(ticks.get(5).did()).as("it goes on with its second step")
                .startsWith("s2 release_hold B-09: RELEASED");
        assertThat(ticks.get(5).scores()).extracting(score -> score.label() + "+" + score.waited())
                .containsExactly("5+5", "10+0");
        assertThat(Scripted.planningQuestions(model)).as("nobody planned it again").hasSize(2);
        assertThat(List.of(quiet, recall)).allSatisfy(
                job -> assertThat(desk.find(job).orElseThrow().state()).isEqualTo("DONE"));
        assertThat(heldBatches(factory)).containsExactly("B-14");

        // A job that can't be labelled isn't lost, and isn't put first either.
        model.respondWith(Scripted::down);
        assertThat(desk.submit("Nuts in a B-14 bar!", null, null).labels())
                .isEqualTo(new Labels(Urgency.THIS_WEEK, Impact.BUSINESS));
    }

    private static List<String> heldBatches(Factory factory) {
        return factory.batches().stream().filter(Factory.BatchView::held).map(Factory.BatchView::batch).toList();
    }
}
