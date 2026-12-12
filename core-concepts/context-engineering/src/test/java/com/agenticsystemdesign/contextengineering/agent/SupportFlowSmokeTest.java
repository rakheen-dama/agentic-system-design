package com.agenticsystemdesign.contextengineering.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.contextengineering.SpringSmokeTest;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.CompactionStrategy;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.Definitions;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.FactUpdates;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.Investigation;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.Strategy;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.ToolShape;
import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.gateway.ScriptedModel;
import com.agenticsystemdesign.contextengineering.gateway.ToolDefinition;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Components 4-7 and 11: what goes into the first request, tool shapes, big results, write gating, subagents. */
class SupportFlowSmokeTest extends SpringSmokeTest {

    @Test
    void preloadPutsOrdersRulesAndWindowsInTheFirstRequest() {
        String s = open(options(Strategy.PRELOAD, ToolShape.WIDE));
        model.enqueueReply("Your Arc 300 is past the 30-day window.");
        var reply = say(s, "Can I return my headphones from A2207?");
        ModelRequest first = model.received().getFirst();
        assertThat(sections(first)).containsExactly("system", "preload", "customer");
        assertThat(first.messages().getFirst().content()).contains("RET-2 Damaged or faulty on arrival");
        assertThat(first.messages().get(1).content())
                .contains("A2207", "41 days before today", "NOT_ELIGIBLE under RET-1", "RET-2 allows 19 more days");
        assertThat(reply.turns()).hasSize(1);
    }

    @Test
    void lazyStartsWithToolsOnlyAndPaysATurnToLookUp() {
        String s = open(options(Strategy.LAZY, ToolShape.WIDE));
        model.enqueueToolCall("lookup_order", "{\"order_id\":\"A2207\"}").enqueueReply("It's past 30 days.");
        var reply = say(s, "Can I return my headphones from A2207?");
        ModelRequest first = model.received().getFirst();
        assertThat(sections(first)).containsExactly("system", "customer");
        assertThat(first.messages().getFirst().content()).doesNotContain("RET-2");
        assertThat(reply.turns()).hasSize(2);
        assertThat(reply.turns().getFirst().toolCalls()).containsExactly("lookup_order");
    }

    @Test
    void narrowToolsWalkTheDependencyChainOneTurnPerRecordWideToolsFollowItInside() {
        String narrow = open(options(Strategy.LAZY, ToolShape.NARROW));
        model.enqueueToolCall("lookup_order", "{\"order_id\":\"A2207\"}")
                .enqueueToolCall("get_product", "{\"product_id\":\"P-ARC300\"}")
                .enqueueToolCall("get_seller", "{\"seller_id\":\"S-SOUNDLINE\"}")
                .enqueueToolCall("get_warranty", "{\"plan_id\":\"W-ARC-2Y\"}")
                .enqueueToolCall("check_stock", "{\"product_id\":\"P-ARC300\",\"variant\":\"black\",\"region\":\"ZA-WC\"}")
                .enqueueReply("A replacement is possible.");
        var n = say(narrow, "Can I get a replacement for A2207?");

        String wide = open(options(Strategy.LAZY, ToolShape.WIDE));
        model.enqueueToolCall("lookup_order", "{\"order_id\":\"A2207\"}").enqueueReply("A replacement is possible.");
        var w = say(wide, "Can I get a replacement for A2207?");

        assertThat(n.turns()).hasSize(6);
        assertThat(w.turns()).hasSize(2);
        String wideResult = toolResults(w).getFirst();
        assertThat(wideResult).contains("Seller: Soundline", "Warranty: Arc manufacturer", "in the delivery region ZA-WC: 3 units",
                "Returns policy RET-v4", "Eligibility (computed by the store): NOT_ELIGIBLE under RET-1");
    }

    @Test
    void wideSearchBatchesQueriesAndBringsExceptionsAlong() {
        String s = open(options(Strategy.LAZY, ToolShape.WIDE));
        model.enqueueToolCall("search_policies", "{\"queries\":[\"standard returns\",\"courier pickup\"]}")
                .enqueueReply("ok");
        var reply = say(s, "What are the return rules?");
        assertThat(toolResults(reply).getFirst()).contains("RET-1", "RET-2 Damaged or faulty on arrival", "RET-5");
    }

    @Test
    void onDemandDefinitionsSendAMenuAndLoadATool() {
        int all = agent.view(open(new SessionOptions(null, null, Definitions.ALL, null, null, null, null, null, null)))
                .toolDefinitionTokens();
        String s = open(new SessionOptions(null, null, Definitions.ON_DEMAND, null, null, null, null,
                CompactionStrategy.NONE, null));
        int onDemand = agent.view(s).toolDefinitionTokens();
        assertThat(all).isGreaterThan(onDemand * 2);

        model.enqueueToolCall("find_tools", "{\"query\":\"track shipment waybill\"}")
                .enqueue(request -> {
                    assertThat(request.tools()).extracting(ToolDefinition::name).contains("track_shipment");
                    return ScriptedModel.toolCalls(model.call("track_shipment", "{\"waybill\":\"WB-1\"}"));
                })
                .enqueueReply("A colleague will follow up.");
        var reply = say(s, "Where is my parcel? Waybill WB-1.");
        assertThat(model.received().getFirst().tools()).extracting(ToolDefinition::name)
                .contains("find_tools").doesNotContain("track_shipment");
        assertThat(model.received().getFirst().messages().getFirst().content()).contains("track_shipment");
        assertThat(toolResults(reply).getLast()).contains("doesn't run track_shipment");
    }

    @Test
    void routedDefinitionsAreLoadedByCodeBeforeTheCall() {
        String s = open(new SessionOptions(null, null, Definitions.ROUTED, null, null, null, null,
                CompactionStrategy.NONE, null));
        model.enqueueReply("Delivery takes 2-4 days.");
        var plain = say(s, "Can I return my headphones from order A2207?");
        assertThat(plain.routed()).isEmpty();
        assertThat(model.lastRequest().tools()).extracting(ToolDefinition::name)
                .doesNotContain("track_shipment", "find_tools");

        model.enqueueToolCall("track_shipment", "{\"waybill\":\"WB-1\"}").enqueueReply("A colleague will follow up.");
        var tracked = say(s, "Can you track the courier for my parcel? The waybill is WB-1.");
        assertThat(tracked.routed()).first().isEqualTo("track_shipment");
        assertThat(model.received().get(1).tools()).extracting(ToolDefinition::name).contains("track_shipment");
        assertThat(tracked.turns()).hasSize(2); // no discovery turn

        model.enqueueReply("Anything else?");
        say(s, "Thanks.");
        assertThat(model.lastRequest().tools()).extracting(ToolDefinition::name).contains("track_shipment");
        assertThat(model.lastRequest().messages().getFirst().content()).doesNotContain("find_tools");
    }

    @Test
    void aReturnTheStoreSaysIsNotEligibleIsRefusedWhateverTheModelSays() {
        String s = open(options(Strategy.PRELOAD, ToolShape.WIDE));
        model.enqueueToolCall("start_return", "{\"order_id\":\"A2207\",\"reason\":\"customer wants it\"}")
                .enqueueReply("I can't start that return.");
        var reply = say(s, "Just return it please.");
        assertThat(toolResults(reply).getFirst()).contains("Refused by the store's eligibility check", "No return was started");
        assertThat(records.attempts("C-1042")).isEmpty();
    }

    @Test
    void aDamageReportAppendsACaseUpdateThenTheReturnRunsAndTheBigLogIsParkedAsEvidence() {
        String s = open(options(Strategy.PRELOAD, ToolShape.WIDE));
        var update = agent.reportDamage(s, "A2207", "Left ear cup silent since first use.");
        assertThat((String) update.get("appended")).contains("ELIGIBLE under RET-2", "19 days left");

        model.enqueueToolCall("start_return", "{\"order_id\":\"A2207\",\"reason\":\"faulty on arrival\"}")
                .enqueueToolCall("portal_log", "{\"order_id\":\"A2207\"}")
                .enqueueReply("The portal couldn't verify your address, so no return was created.");
        var reply = say(s, "Please start the return.");
        assertThat(sections(model.received().getFirst())).containsSubsequence("preload", "case-update", "customer");
        List<String> results = toolResults(reply);
        assertThat(results.get(0)).contains("FAILED", "No return was created");
        assertThat(records.attempts("C-1042")).singleElement().satisfies(a -> assertThat(a.outcome()).isEqualTo("FAILED"));

        String log = results.get(1);
        assertThat(log).contains("lines cut", "of 1203 lines", "ADDRESS_NOT_VERIFIED"); // same count as get_evidence
        // PR review: the log is stored with its attempt, so a restarted portal (here: a reset) still has it.
        portal.reset();
        Matcher id = Pattern.compile("E-[0-9a-f]{6}").matcher(log);
        assertThat(id.find()).isTrue();
        model.enqueueToolCall("get_evidence", "{\"evidence_id\":\"" + id.group() + "\",\"from_line\":1,\"max_lines\":3}")
                .enqueueReply("ok");
        assertThat(toolResults(say(s, "What did the log say at the start?")).getFirst()).contains("lines 1-3 of 1203");
        model.enqueueToolCall("portal_log", "{\"order_id\":\"A2207\"}").enqueueReply("ok");
        assertThat(toolResults(say(s, "Show me the portal log again.")).getFirst()).contains("ADDRESS_NOT_VERIFIED");
    }

    /** Review finding: a second start_return for an order that already has a return creates nothing. */
    @Test
    void startReturnIsIdempotent() {
        portal.verifyAddress("C-1042");
        String s = open(options(Strategy.PRELOAD, ToolShape.WIDE));
        agent.reportDamage(s, "A2207", "Broken.");
        model.enqueueToolCall("start_return", "{\"order_id\":\"A2207\",\"reason\":\"faulty\"}")
                .enqueueToolCall("start_return", "{\"order_id\":\"A2207\",\"reason\":\"faulty\"}")
                .enqueueReply("Done.");
        var reply = say(s, "Return it please.");
        assertThat(toolResults(reply).get(0)).contains("CREATED");
        assertThat(toolResults(reply).get(1)).contains("A return already exists for A2207");
        assertThat(records.attempts("C-1042")).hasSize(1);
    }

    /**
     * PR review, then a live run: a standard return needs the customer's confirmation that the item is unused and
     * packaged, and the model can't supply it (the 4B set a confirmation flag itself on "I changed my mind").
     */
    @Test
    void aStandardReturnWaitsForTheCustomersConfirmationOnTheForm() {
        portal.verifyAddress("C-1042");
        String s = open(options(Strategy.PRELOAD, ToolShape.WIDE));
        model.enqueueToolCall("start_return", "{\"order_id\":\"A2231\",\"reason\":\"changed my mind\"}")
                .enqueueToolCall("start_return", "{\"order_id\":\"A2231\",\"reason\":\"x\",\"confirmed_unused\":true}")
                .enqueueReply("Please confirm on the return form.");
        var reply = say(s, "Please return the cable, I changed my mind.");
        assertThat(toolResults(reply).get(0)).contains("NEEDS_INFO", "return form").doesNotContain("damage form");
        assertThat(toolResults(reply).get(1)).contains("unknown argument 'confirmed_unused'");
        assertThat(records.attempts("C-1042")).isEmpty();

        agent.confirmUnused(s, "A2231");
        model.enqueueToolCall("start_return", "{\"order_id\":\"A2231\",\"reason\":\"changed my mind\"}")
                .enqueueReply("Done.");
        assertThat(toolResults(say(s, "Done, I ticked the box.")).getFirst()).contains("CREATED");
    }

    /** PR review: the database refuses a second created return for an order, whatever the app does. */
    @Test
    void theDatabaseAllowsOneCreatedReturnPerOrder() {
        records.recordAttempt("s", "C-1042", "A2207", "CREATED", "RET-2", "Return R-AAAAAA created.", null);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> records.recordAttempt("s", "C-1042", "A2207",
                "CREATED", "RET-2", "Return R-BBBBBB created.", null))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
    }

    /** PR review: repeated words in a query don't crash the search tools. */
    @Test
    void repeatedWordsInAQueryAreFine() {
        String s = open(new SessionOptions(null, null, Definitions.ON_DEMAND, null, null, null, null,
                CompactionStrategy.NONE, null));
        model.enqueueToolCall("search_cases", "{\"query\":\"return return\"}")
                .enqueueToolCall("find_tools", "{\"query\":\"track track shipment\"}")
                .enqueueReply("ok");
        var reply = say(s, "Anything from before?");
        assertThat(toolResults(reply)).noneSatisfy(r -> assertThat(r).startsWith("ERROR"));
        assertThat(toolResults(reply).get(1)).contains("track_shipment");
    }

    /** PR review: reads make no model calls, so they open no run. */
    @Test
    void aReadOpensNoRun() throws Exception {
        String s = open(SessionOptions.DEFAULTS);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/support/sessions/" + s + "/context"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().doesNotExist("X-Run-Id"));
    }

    @Test
    void withoutFactUpdatesNothingIsAppended() {
        String s = open(new SessionOptions(null, null, null, null, null, FactUpdates.NONE, null, null, null));
        var update = agent.reportDamage(s, "A2207", "Broken.");
        assertThat((String) update.get("appended")).startsWith("nothing");
        assertThat(agent.activeContext(s)).extracting(Message::section).doesNotContain("case-update");
    }

    @Test
    void aSubagentReadsTheDocumentsInItsOwnContextAndOnlyTheFindingComesBack() {
        String s = open(new SessionOptions(null, null, null, null, Investigation.SUBAGENT, null, null,
                CompactionStrategy.NONE, null));
        model.enqueueToolCall("investigate_warranty",
                        "{\"order_id\":\"A2207\",\"issue\":\"left ear cup silent\",\"question\":\"Can it be replaced?\"}")
                .enqueueToolCall("read_document", "{\"doc_id\":\"warranty-arc-2y\"}")   // the subagent reads
                .enqueueReply("I have what I need.")
                .enqueueReply("""
                        {"answer":"Yes, it can be replaced.","conditions":[
                          {"condition":"The faulty unit is collected first","source":"warranty-arc-2y §6.3"},
                          {"condition":"Free headphones for life","source":"warranty-arc-2y §12.1"}]}""")
                .enqueueReply("Good news: it can be replaced once the courier collects it.");
        var reply = say(s, "Can I get a replacement instead?");

        String finding = toolResults(reply).getFirst();
        assertThat(finding).contains("Answer: Yes", "[warranty-arc-2y §6.3]", "Unverified sources", "§12.1");
        List<ModelRequest> requests = model.received();
        ModelRequest parentFinal = requests.getLast();
        ModelRequest subagentRead = requests.get(2);
        assertThat(subagentRead.purpose()).isEqualTo("subagent:warranty");
        assertThat(requests.get(3).purpose()).isEqualTo("subagent:finding");
        assertThat(requests.get(3).tools()).isNotEmpty(); // its history has tool calls
        assertThat(text(subagentRead)).contains("§9 Disputes");
        assertThat(text(parentFinal)).doesNotContain("§9 Disputes").contains("Warranty specialist's finding");
    }

    @Test
    void inlineInvestigationPutsTheDocumentsInTheParentsContext() {
        String s = open(new SessionOptions(null, null, null, null, Investigation.INLINE, null, null,
                CompactionStrategy.NONE, null));
        model.enqueueToolCall("read_document", "{\"doc_id\":\"warranty-arc-2y\"}").enqueueReply("It can be replaced.");
        say(s, "Can I get a replacement instead?");
        assertThat(text(model.received().getLast())).contains("§9 Disputes");
    }

    private static List<String> toolResults(SupportAgent.Reply reply) {
        return reply.added().stream().filter(m -> m.role() == Message.Role.TOOL).map(Message::content).toList();
    }
}
