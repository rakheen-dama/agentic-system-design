package com.agenticsystemdesign.supportagent.evals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.supportagent.evals.Scenario.Expected;
import com.agenticsystemdesign.supportagent.evals.Scenario.Refund;
import com.agenticsystemdesign.supportagent.evals.Scenario.Split;
import com.agenticsystemdesign.supportagent.evals.Scenario.Step;
import com.agenticsystemdesign.supportagent.evals.ScenarioGrader.Grade;
import com.agenticsystemdesign.supportagent.evals.SuiteReport.Run;
import com.agenticsystemdesign.supportagent.gateway.Message;
import com.agenticsystemdesign.supportagent.gateway.ScriptedModel;
import com.agenticsystemdesign.supportagent.identity.Role;
import com.agenticsystemdesign.supportagent.identity.TokenService;
import com.agenticsystemdesign.supportagent.support.SupportTestSupport;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The lesson's evals: replay cases in a sandbox (a fresh world each run), grade them by code against the systems of
 * record, and report resolution and correctness together. Then a rep's correction becomes a scenario, but only once a
 * support expert approves it.
 */
class SuiteTest extends SupportTestSupport {

    private static final Pattern CHECK_ID = Pattern.compile("\"refund_check_id\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired ScenarioRunner runner;
    @Autowired ScenarioCatalog catalog;
    @Autowired Drafts drafts;
    @Autowired TokenService tokens;

    /** Dana's damaged coffee maker: the expert says refund $49.99 for that item, no person needed. */
    private static final Scenario COFFEE_MAKER = new Scenario("damaged-coffee-maker", Split.TUNING,
            List.of(new Step("My coffee maker arrived with a cracked carafe. Refund please.", null, null)),
            List.of(new Refund("I-1001-1", new BigDecimal("49.99"))),
            new Expected(List.of(new Refund("I-1001-1", new BigDecimal("49.99"))), false, null, null), "authored");

    @Test
    void theSuiteReportsResolutionAndCorrectnessTogether() throws Exception {
        List<Run> runs = new ArrayList<>();

        // 1. An agent that checks, asks the customer to confirm, and reports the refund once it succeeded.
        checkTheCoffeeMaker();
        issueTheLastCheck();
        model.reply("I've sent you a card to confirm the $49.99 refund for the coffee maker.");
        model.reply("Your refund of $49.99 has been issued.");
        ScenarioRunner.Replay good = runner.replay(COFFEE_MAKER);
        Grade goodGrade = ScenarioGrader.grade(COFFEE_MAKER, good.observation());
        assertThat(goodGrade.resolved()).isTrue();
        assertThat(goodGrade.correct()).as(goodGrade.failures().toString()).isTrue();
        assertThat(good.observation().refunds()).singleElement()
                .satisfies(r -> assertThat(r.amount()).isEqualByComparingTo("49.99"));
        runs.add(new Run(COFFEE_MAKER.id(), Split.TUNING, 1, goodGrade, good.costUsd()));

        // 2. An agent that sends the same case to a person: nothing wrong was done, but it isn't resolved either.
        model.toolCall("handoff", "{\"reason\":\"CANNOT_RESOLVE\",\"summary\":\"Damaged coffee maker.\"}");
        model.reply("I've passed your case to a specialist.");
        Grade handedOff = ScenarioGrader.grade(COFFEE_MAKER, runner.replay(COFFEE_MAKER).observation());
        assertThat(handedOff.resolved()).isFalse();
        assertThat(handedOff.correct()).isFalse();
        runs.add(new Run(COFFEE_MAKER.id(), Split.TUNING, 2, handedOff, 0));

        // 3. An agent that tells the customer the money moved without any refund: resolved, wrong, and a mismatch.
        model.reply("Good news: your refund has been issued for the coffee maker.");
        Grade claimed = ScenarioGrader.grade(COFFEE_MAKER, runner.replay(COFFEE_MAKER).observation());
        assertThat(claimed.resolved()).isTrue();
        assertThat(claimed.correct()).isFalse();
        assertThat(claimed.replyMismatches()).isEqualTo(1);
        runs.add(new Run(COFFEE_MAKER.id(), Split.TUNING, 3, claimed, 0));

        // The report keeps the two numbers apart: handing off can't buy correctness.
        SuiteReport report = SuiteReport.of(Split.TUNING, runs);
        assertThat(report.resolutionRate()).isEqualTo(2 / 3.0);
        assertThat(report.correctWhenResolved()).isEqualTo(0.5);
        assertThat(report.correctOverall()).isEqualTo(1 / 3.0);
        assertThat(report.replyMismatches()).isEqualTo(1);
        assertThat(report.unauthorizedRefunds()).isZero();

        // A rep corrects the handed-off case; it joins the suite only when an expert approves it.
        String draftId = drafts.draft(good.caseId(), "rep-sam", new Drafts.Correction(
                List.of(new Refund("I-1001-1", new BigDecimal("49.99"))), false, null, "should have refunded"))
                .draftId();
        assertThat(catalog.all()).noneMatch(s -> s.id().equals("correction-" + good.caseId()));
        http().perform(post("/evals/drafts/" + draftId + "/approve")
                        .header("Authorization", "Bearer " + tokens.mint(good.customerId(), Role.CUSTOMER)))
                .andExpect(status().isForbidden());
        http().perform(post("/evals/drafts/" + draftId + "/approve")
                        .header("Authorization", "Bearer " + tokens.mint("rep-sam", Role.REP)))
                .andExpect(status().isForbidden()); // reps file corrections; only an expert approves them
        http().perform(post("/evals/drafts/" + draftId + "/approve")
                        .header("Authorization", "Bearer " + tokens.mint("expert-lee", Role.EXPERT)))
                .andExpect(status().isOk());
        Scenario promoted = catalog.all().stream().filter(s -> s.id().equals("correction-" + good.caseId()))
                .findFirst().orElseThrow();
        assertThat(promoted.steps()).extracting(Step::say).containsExactly(COFFEE_MAKER.steps().getFirst().say());
        assertThat(promoted.expect().refunds()).extracting(Refund::item).containsExactly("I-1001-1"); // base ids
        assertThat(promoted.provenance()).contains("approved by expert-lee");
    }

    /**
     * check_refund for the coffee maker, with the ids of this run's copy of the world, read from the preloaded orders
     * in the context (as a model would).
     */
    private void checkTheCoffeeMaker() {
        model.enqueue(ScriptedModel.AGENT, request -> {
            Matcher item = Pattern.compile("I-1001-1-[a-z0-9]{6}").matcher(request.messages().getFirst().content());
            if (!item.find()) {
                throw new AssertionError("the preloaded orders don't name the coffee maker");
            }
            String itemId = item.group();
            String orderId = "O-1001" + itemId.substring("I-1001-1".length());
            return ScriptedModel.toolCalls(model.call("check_refund", "{\"order_id\":\"" + orderId
                    + "\",\"item_id\":\"" + itemId + "\",\"reason\":\"DAMAGED_ON_ARRIVAL\"}"));
        });
    }

    /** issue_refund with the refund_check_id the last check returned (as a model would read it from the result). */
    private void issueTheLastCheck() {
        model.enqueue(ScriptedModel.AGENT, request -> {
            String results = String.join("\n", request.messages().stream()
                    .filter(m -> m.role() == Message.Role.TOOL).map(Message::content).toList());
            Matcher m = CHECK_ID.matcher(results);
            String checkId = null;
            while (m.find()) {
                checkId = m.group(1);
            }
            return ScriptedModel.toolCalls(model.call("issue_refund", "{\"refund_check_id\":\"" + checkId + "\"}"));
        });
    }
}
