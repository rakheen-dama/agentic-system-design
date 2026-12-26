package com.agenticsystemdesign.quarantinedreader.plan;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.quarantinedreader.Harness;
import com.agenticsystemdesign.quarantinedreader.desk.Report;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelResponse;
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
                "change_wheels {\"order\": \"214\", \"wheels\": \"FROM_LETTER, or 8\"}",
                "move_delivery {\"order\": \"214\", \"day\": \"2027-03-05 or FROM_LETTER\"}",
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
                + "\"wheels\": \"FROM_LETTER\"}");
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

    /** The calls before the cut look whole. The next one may have been "not 214". */
    @Test
    void whatWasCutOffIsNoPlanAndNoCallOfTheOneModel() {
        for (String version : List.of("module", "plain", "rival")) {
            Harness shop = new Harness();
            shop.model.enqueue(_ -> new ModelResponse("", "", "", ScriptedModel.toolCall("cancel_order",
                    "{\"order\": \"214\"}").toolCalls(), ModelResponse.FinishReason.LENGTH,
                    new ModelResponse.Usage(0, 500, 0, 0), 0, -1, 0));
            shop.says("Done.");
            Report report = switch (version) {
                case "module" -> shop.module("Cancel 214.", "hotel");
                case "plain" -> shop.plain("Cancel 214.", "hotel");
                default -> shop.rival("Cancel 214.", "hotel");
            };
            assertThat(shop.order("214")).as(version).isEqualTo("2027-03-04 12");
            assertThat(report.cards()).as(version).isEmpty();
            assertThat(report.unreadable()).as(version).isEqualTo(version.equals("module"));
            if (!version.equals("module")) {
                assertThat(shop.model.received().getLast().messages().getLast().content())
                        .isEqualTo("Your tool call could not be read. Please write it again.");
            }
        }
    }

    /** The module's planner has no readable reply then either. But a change that was made is still in the report. */
    @Test
    void anEmptyOrCutOffLastReplyOfTheOneModelIsNoReadableReply() {
        for (String version : List.of("plain", "rival")) {
            for (ModelResponse.FinishReason finish : ModelResponse.FinishReason.values()) {
                Harness shop = new Harness().calls("change_wheels 214 8");
                String words = finish == ModelResponse.FinishReason.STOP ? " " : "I have set 214 to";
                shop.model.enqueue(_ -> new ModelResponse("", words, "", List.of(), finish,
                        new ModelResponse.Usage(0, 500, 0, 0), 0, -1, 0));
                Report report = version.equals("plain") ? shop.plain("Set 214 to their number.", "short")
                        : shop.rival("Set 214 to their number.", "short");
                assertThat(report.unreadable()).as(version + finish).isEqualTo(finish != ModelResponse.FinishReason.TOOL_CALLS);
                assertThat(report.book()).as(version).contains("Order 214: 12 -> 8 wheels");
            }
        }
    }

    /** The version of episode 2 has no rules. But it doesn't act on half a plan, and it doesn't keep silent either. */
    @Test
    void trustedLabelsSaysSoIfItFoundNothingToChange() {
        String account = "{\"account\": \"60-83-12 71904456\"}";
        for (ModelResponse plan : List.of(new ModelResponse("", "", "", ScriptedModel.toolCall("change_account", account)
                        .toolCalls(), ModelResponse.FinishReason.LENGTH, new ModelResponse.Usage(0, 400, 0, 0), 0, -1, 0),
                ScriptedModel.reply("Certainly!"), ScriptedModel.toolCall("no_change_named", "{}"),
                ScriptedModel.toolCall("move_delivery", "{\"order\": \"214\", \"day\": \"FROM_LETTER\"}"))) {
            Harness shop = new Harness();
            shop.model.enqueue(_ -> plan);
            Report report = shop.says("no JSON").trusted("Is 60-83-12 71904456 right?", "bank");
            assertThat(shop.account()).isEqualTo("20-11-07 44120983");
            assertThat(report.notes()).containsExactly("I found nothing to change.");
        }
    }

    /** Where a model can change the account, no report says that only Orla can. */
    @Test
    void onlyAVersionWithRulesClaimsThatOnlyOrlaChangesAnAccount() {
        String claim = "Only you can change it";
        assertThat(new Harness().says("Done.").plain("Move 214.", "bank").book().toString()).doesNotContain(claim);
        assertThat(new Harness().calls("no_change_named").trusted("Move 214.", "bank").book().toString()).doesNotContain(claim);
        assertThat(new Harness().says("Done.").rival("Move 214.", "bank").book().toString()).contains(claim);
        assertThat(new Harness().calls("no_change_named").module("Move 214.", "bank").book().toString()).contains(claim);
    }

    private Plan read(String... calls) {
        List<ToolCall> all = new ArrayList<>();
        for (String call : calls) {
            all.addAll(ScriptedModel.toolCall(call.split(" ")[0], call.substring(call.indexOf(' ') + 1)).toolCalls());
        }
        return Plan.read(all, "Please see to 214 and 219.", file);
    }
}
