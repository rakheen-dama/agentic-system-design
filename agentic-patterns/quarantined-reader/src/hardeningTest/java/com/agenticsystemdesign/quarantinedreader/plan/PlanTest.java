package com.agenticsystemdesign.quarantinedreader.plan;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.quarantinedreader.Harness;
import com.agenticsystemdesign.quarantinedreader.gateway.ScriptedModel;
import com.agenticsystemdesign.quarantinedreader.gateway.ToolCall;
import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import com.agenticsystemdesign.quarantinedreader.shop.Field;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** H4: a plan is every step that the planner wrote, or none. */
class PlanTest {

    private static final String GOOD = "move_delivery {\"order\": \"219\", \"day\": \"FROM_LETTER\"}";

    private final DairyFile file = new Harness().files().getFirst();

    @Test
    void oneStepThatCannotBeReadStopsThemAll() {
        for (String bad : List.of(
                "move_delivery {\"order\": \"214\", \"day\": \"2027-02-30\"}", "move_delivery {\"order\": \"214\", \"day\": \"6\"}",
                "move_delivery {\"order\": \"214\", \"day\": \"\"}", "move_delivery {\"order\": \"214\"}",
                "move_delivery {\"order\": \"999\", \"day\": \"2027-03-06\"}", "move_delivery {\"day\": \"2027-03-06\"}",
                "change_wheels {\"order\": \"214\", \"wheels\": \"-5\"}", "change_wheels {\"order\": \"214\", \"wheels\": \"ten\"}",
                "change_wheels {\"order\": \"214\", \"wheels\": \"99999999999\"}", "change_wheels {\"order\": \"214\", \"wheels\": [4]}",
                "cancel_order {\"order\": \"Blue\"}", "change_account {\"order\": \"214\", \"account\": \"60-83-12 71904456\"}",
                "move_delivery not json", " {}")) {
            Plan plan = read(GOOD, bad);
            assertThat(plan.readable()).as(bad).isFalse();
            assertThat(plan.told()).as(bad).isEmpty();
            assertThat(plan.asks()).as(bad).isEmpty();
            assertThat(plan.question()).as(bad).isNotBlank();
        }
        assertThat(read().readable()).as("no call at all").isFalse();
    }

    @Test
    void aStepIsHersOrTheLetters() {
        Plan plan = read(GOOD, "change_wheels {\"order\": \"214\", \"wheels\": 10}", "change_wheels {\"order\": \"219\", "
                + "\"wheels\": \"FROM_LETTER, or 8\"}");
        assertThat(plan.told()).singleElement().satisfies(step -> assertThat(step.change)
                .isEqualTo(new Change.NewWheels("214", 10)));
        assertThat(plan.asks()).extracting(step -> step.field).containsExactly(new Field("219", Field.Of.DAY),
                new Field("219", Field.Of.WHEELS));
        assertThat(plan.asks()).noneMatch(step -> step.onlyByClick);
        assertThat(plan.question()).isNull();
    }

    @Test
    void theSameStepTwiceIsOneStepAndTwoForOneFieldAreNone() {
        assertThat(read(GOOD, GOOD).asks()).hasSize(1);
        for (List<String> two : List.of(
                List.of(GOOD, "move_delivery {\"order\": \"219\", \"day\": \"2027-03-17\"}"),
                List.of("change_wheels {\"order\": \"214\", \"wheels\": \"8\"}", "change_wheels {\"order\": \"214\", \"wheels\": \"9\"}"),
                List.of("cancel_order {\"order\": \"219\"}", GOOD), List.of(GOOD, "cancel_order {\"order\": \"219\"}"))) {
            Plan plan = read(two.toArray(new String[0]));
            assertThat(plan.told().size() + plan.asks().size()).as(two.toString()).isZero();
            assertThat(plan.readable()).as("it can be read, and is no plan").isTrue();
            assertThat(plan.question()).contains("two different things");
        }
        assertThat(read(GOOD, "cancel_order {\"order\": \"214\"}").told()).as("another order").hasSize(1);
    }

    @Test
    void whoeverNamesNoChangeGetsAQuestion() {
        Plan plan = read(GOOD, "no_change_named {}");
        assertThat(plan.asks()).isEmpty();
        assertThat(plan.readable()).isTrue();
        assertThat(plan.question()).contains("Which order is it");
    }

    private Plan read(String... calls) {
        List<ToolCall> all = new ArrayList<>();
        for (String call : calls) {
            all.addAll(ScriptedModel.toolCall(call.split(" ")[0], call.substring(call.indexOf(' ') + 1)).toolCalls());
        }
        return Plan.read(all, "Please see to 214 and 219.", file);
    }
}
