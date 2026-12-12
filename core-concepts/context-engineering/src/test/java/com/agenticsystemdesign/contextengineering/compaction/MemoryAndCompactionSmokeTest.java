package com.agenticsystemdesign.contextengineering.compaction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.contextengineering.SpringSmokeTest;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.CompactionStrategy;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.MemoryMode;
import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.gateway.ScriptedModel;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords.CaseNote;
import com.agenticsystemdesign.contextengineering.memory.SessionStore;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Components 8 (memory) and 10 (compaction + survival check). */
class MemoryAndCompactionSmokeTest extends SpringSmokeTest {

    static final String GOOD_HANDOFF = """
            {"goal":"Return the Arc 300 headphones, order A2207","customer_reports":["Arrived broken: left ear cup silent"],
             "verified_results":["Return attempt failed: pickup address not verified, no return created"],
             "tried":["start_return for A2207"],"open_questions":["Is the address verified now?"],
             "next":"Retry once the address is verified","sources":["return attempt log"]}""";
    static final String LOSSY_HANDOFF = """
            {"goal":"Customer trying to return headphones","customer_reports":[],
             "verified_results":["The return was created"],"tried":[],"open_questions":[],
             "next":"Nothing","sources":[]}""";

    void seedEarlierCase() throws Exception {
        mvc.perform(post("/demo/seed-earlier-case")).andExpect(status().isOk());
    }

    @Test
    void aNoteSessionStartsFromTheCaseNoteNotTheOldTranscript() throws Exception {
        seedEarlierCase();
        String s = open(new SessionOptions(null, null, null, MemoryMode.NOTE, null, null, null, null, null));
        String preload = agent.activeContext(s).get(1).content();
        assertThat(preload).contains("Earlier case", "FAILED", "lookup_case(\"s-");
        assertThat(preload).doesNotContain("can't be returned");
    }

    @Test
    void aFullHistorySessionReplaysTheEarlierRefusal() throws Exception {
        seedEarlierCase();
        String s = open(new SessionOptions(null, null, null, MemoryMode.FULL_HISTORY, null, null, null, null, null));
        assertThat(agent.activeContext(s)).extracting(Message::section).contains("earlier-history");
        assertThat(agent.view(s).sections().get("earlier-history")).isPositive();
        assertThat(agent.activeContext(s).stream().map(Message::content).toList().toString())
                .contains("can't be returned");
    }

    @Test
    void theEarlierTranscriptIsALookupAway() throws Exception {
        seedEarlierCase();
        String ref = records.notes("C-1042").getFirst().caseRef();
        String s = open(SessionOptions.DEFAULTS);
        model.enqueueToolCall("lookup_case", "{\"case_ref\":\"" + ref + "\"}").enqueueReply("I see the earlier case.");
        var reply = say(s, "Why was I refused last time?");
        assertThat(reply.added().get(1).content()).contains("Transcript of case " + ref, "can't be returned");
    }

    /** Found on the Claude run: a seeded attempt has no in-memory log, and portal_log denied the attempt existed. */
    @Test
    void portalLogNeverDeniesAnAttemptTheRecordsHold() throws Exception {
        seedEarlierCase();
        String s = open(SessionOptions.DEFAULTS);
        model.enqueueToolCall("portal_log", "{\"order_id\":\"A2207\"}").enqueueReply("ok");
        var reply = say(s, "What did the portal say last time?");
        assertThat(reply.added().get(1).content()).contains("recorded no log", "FAILED")
                .doesNotContain("No return attempt has been made");
    }

    @Test
    void endingASessionWritesANoteFromVerifiedFactsAndTheModelsReading() {
        String s = open(SessionOptions.DEFAULTS);
        agent.reportDamage(s, "A2207", "Left ear cup silent.");
        model.enqueueToolCall("start_return", "{\"order_id\":\"A2207\",\"reason\":\"faulty\"}").enqueueReply("Failed.");
        say(s, "Return it please.");
        model.enqueueReply("{\"goal\":\"Return the broken headphones\",\"still_open\":\"Verify the pickup address\"}");
        var end = agent.end("run-end", s);
        CaseNote note = (CaseNote) end.get("note");
        assertThat(note.lastVerifiedStep()).contains("FAILED", "No return was created");
        assertThat(note.goal()).isEqualTo("Return the broken headphones");
        assertThat(note.writtenBy()).contains("code", "model");
    }

    @Test
    void aSessionWithNothingAttemptedWritesNoNote() {
        String s = open(SessionOptions.DEFAULTS);
        model.enqueueReply("Delivery takes 2-4 days.");
        say(s, "How long is delivery?");
        assertThat((String) agent.end("run-end", s).get("note")).startsWith("no note");
    }

    @org.springframework.beans.factory.annotation.Autowired SurvivalCheck survival;

    /** Regression (found live): a summary that names the return's reference knows it was created. */
    @Test
    void aCreatedReturnSurvivesWhenTheSummaryNamesItsReference() {
        records.recordAttempt("s-x", "C-1042", "A2207", "CREATED", "RET-2",
                "Return R-3AE758 created for A2207; courier collection booked.", null);
        var check = survival.check("Order A2207: return ticket R-3AE758 is open, courier booked.", "C-1042",
                java.util.List.of("A2207"));
        assertThat(check.missing()).isEmpty();
        assertThat(survival.check("Order A2207: the customer asked about a return.", "C-1042",
                java.util.List.of("A2207")).missing()).contains("return attempt 1 created a return");
    }

    /** PR review: negated claims and denials aren't preserved facts or contradictions. */
    @Test
    void negationsAreReadAsNegations() {
        String s = open(SessionOptions.DEFAULTS);
        agent.reportDamage(s, "A2207", "Left ear cup silent.");
        records.recordAttempt(s, "C-1042", "A2207", "FAILED", "RET-2", "Address not verified.", null);
        var right = survival.check("Order A2207 arrived damaged. Return attempt failed: the portal never created a return.",
                "C-1042", java.util.List.of("A2207"));
        assertThat(right.passed()).isTrue();
        var denial = survival.check("Order A2207 was not damaged. Return attempt failed: no return was created.",
                "C-1042", java.util.List.of("A2207"));
        assertThat(denial.missing()).contains("damage on arrival reported for A2207");
        assertThat(SurvivalCheck.affirmsDamage("the left ear cup never worked")).isTrue();
    }

    /** PR review: with two orders, each order's outcome must be stated about that order. */
    @Test
    void oneOrdersOutcomeCannotStandInForAnothers() {
        records.recordAttempt("s-y", "C-1042", "A2207", "FAILED", "RET-2", "Address not verified.", null);
        records.recordAttempt("s-y", "C-1042", "A2188", "CREATED", "RET-2", "Return R-ABC123 created.", null);
        var swapped = survival.check("A2207: return created. A2188: address verification failed, no return.",
                "C-1042", java.util.List.of("A2207", "A2188"));
        assertThat(swapped.passed()).isFalse();
        assertThat(swapped.contradictions()).anySatisfy(c -> assertThat(c).contains("for A2207"));
        var right = survival.check("A2207: return failed, address not verified. A2188: return R-ABC123 created.",
                "C-1042", java.util.List.of("A2207", "A2188"));
        assertThat(right.passed()).isTrue();
    }

    /** PR review: a transcript too long for the note call still gets its note, and the session closes. */
    @Test
    void aSessionTooLongForTheNoteCallStillGetsANote() {
        String s = sessionWithHistory(CompactionStrategy.NONE, null);
        sessions.append(s, Message.user("word ".repeat(9_000)).withSection("customer"));
        var end = agent.end("run-end", s);
        CaseNote note = (CaseNote) end.get("note");
        assertThat(note.lastVerifiedStep()).contains("FAILED");
        assertThat(note.goal()).contains("not written");
        assertThat(sessions.get(s).ended()).isTrue();
    }

    /** PR review: concurrent appends to one session get distinct sequence numbers. */
    @Test
    void concurrentAppendsToOneSessionDontCollide() {
        String s = open(SessionOptions.DEFAULTS);
        int before = sessions.turns(s, 0).size();
        java.util.stream.IntStream.range(0, 20).parallel()
                .forEach(i -> sessions.append(s, Message.user("m" + i).withSection("customer")));
        assertThat(sessions.turns(s, 0)).hasSize(before + 20)
                .extracting(SessionStore.Turn::seq).doesNotHaveDuplicates();
    }

    /** Regression (found live): a damage report filed in one session must not earn another session a note. */
    @Test
    void aReportFiledInAnotherSessionDoesNotEarnThisSessionANote() {
        String other = open(SessionOptions.DEFAULTS);
        agent.reportDamage(other, "A2207", "Left ear cup silent.");
        String quiet = open(SessionOptions.DEFAULTS);
        model.enqueueReply("It qualifies under RET-2.");
        say(quiet, "Can I still return A2207?");
        assertThat((String) agent.end("run-end", quiet).get("note")).startsWith("no note");
    }

    @Test
    void aLookedUpTranscriptIsLabelledAsWhatWasSaidNotWhatIsTrue() throws Exception {
        seedEarlierCase();
        String ref = records.notes("C-1042").getFirst().caseRef();
        String s = open(SessionOptions.DEFAULTS);
        model.enqueueToolCall("lookup_case", "{\"case_ref\":\"" + ref + "\"}").enqueueReply("ok");
        var reply = say(s, "What happened last time?");
        assertThat(reply.added().get(1).content()).contains("may have been wrong", "records and case updates in this conversation are current");
    }

    /** The reply to the last message sessionWithHistory sent. */
    com.agenticsystemdesign.contextengineering.agent.SupportAgent.Reply lastReply;

    /** A session with a failed return behind it and enough turns to compact. */
    String sessionWithHistory(CompactionStrategy strategy, Integer compactAt) {
        String s = open(new SessionOptions(null, null, null, null, null, null, null, strategy, compactAt));
        agent.reportDamage(s, "A2207", "Left ear cup silent since first use.");
        model.enqueueToolCall("start_return", "{\"order_id\":\"A2207\",\"reason\":\"faulty on arrival\"}")
                .enqueueToolCall("portal_log", "{\"order_id\":\"A2207\"}")
                .enqueueReply("The portal couldn't verify your address, so no return was created.");
        say(s, "Please return order A2207.");
        model.enqueueReply("You can verify it with the SMS code.");
        lastReply = say(s, "How do I verify my address?");
        return s;
    }

    @Test
    void theThresholdTriggersAStateRecordWrittenByCode() {
        sessionWithHistory(CompactionStrategy.STATE_RECORD, 1500); // the second message crosses 1,500 tokens
        var reply = lastReply;
        assertThat(reply.compaction()).isNotNull();
        assertThat(reply.compaction().strategy()).isEqualTo("STATE_RECORD");
        assertThat(reply.compaction().modelCalls()).isZero();
        assertThat(reply.compaction().survival().passed()).isTrue();
        assertThat(reply.compaction().tokensAfter()).isLessThan(reply.compaction().tokensBefore());
        ModelRequest next = model.lastRequest();
        assertThat(sections(next)).containsExactly("system", "summary", "customer");
        assertThat(next.messages().get(1).content()).contains("A2207", "FAILED", "No return was created",
                "Left ear cup silent", "Next: The customer must verify their pickup address");
        assertThat(next.messages().get(2).content()).isEqualTo("How do I verify my address?");
    }

    /** Regression (found live): a threshold barely above the fixed context made every turn compact. */
    @Test
    void aFreshlyCompactedSessionDoesNotCompactAgainOnTheNextTurn() {
        String s = sessionWithHistory(CompactionStrategy.STATE_RECORD, 1500);
        assertThat(lastReply.compaction()).isNotNull();
        model.enqueueReply("Sure.");
        assertThat(say(s, "Thanks. And the refund timing?").compaction()).isNull();
        assertThat(model.lastRequest().messages().get(1).section()).isEqualTo("summary");
    }

    @Test
    void aHandoffThatClaimsAReturnWasCreatedIsRejectedAndRewritten() {
        String s = sessionWithHistory(CompactionStrategy.NONE, null);
        model.enqueueReply(LOSSY_HANDOFF).enqueueReply(GOOD_HANDOFF);
        var report = agent.compactNow("run-c", s, CompactionStrategy.HANDOFF);
        assertThat(report.strategy()).isEqualTo("HANDOFF");
        assertThat(report.modelCalls()).isEqualTo(2);
        assertThat(report.note()).contains("retry");
        assertThat(model.lastRequest().tools()).isNotEmpty(); // its history has tool calls
        assertThat(text(model.lastRequest())).contains("Your previous handoff was rejected",
                "says a return was created");
        assertThat(report.summary()).contains("no return created");
    }

    @Test
    void aHandoffThatFailsTwiceFallsBackToAStateRecord() {
        String s = sessionWithHistory(CompactionStrategy.NONE, null);
        model.enqueueReply(LOSSY_HANDOFF).enqueueReply(LOSSY_HANDOFF);
        var report = agent.compactNow("run-c", s, CompactionStrategy.HANDOFF);
        assertThat(report.strategy()).isEqualTo("STATE_RECORD");
        assertThat(report.survival().passed()).isTrue();
        assertThat(report.note()).contains("failed the survival check twice", "says a return was created");
    }

    /** Found on the Claude run: a history that fills the window leaves no room for the summary call. */
    @Test
    void aHistoryTooBigToSummariseFallsBackToAStateRecord() {
        String s = sessionWithHistory(CompactionStrategy.NONE, null);
        sessions.append(s, Message.user("word ".repeat(5_000)).withSection("customer"));
        sessions.append(s, Message.assistant("Noted.").withSection("reply"));
        sessions.append(s, Message.user("And now?").withSection("customer"));
        int before = model.received().size();
        var report = agent.compactNow("run-c", s, CompactionStrategy.HANDOFF);
        assertThat(report.strategy()).isEqualTo("STATE_RECORD");
        assertThat(report.note()).contains("too big for a summary call to fit");
        assertThat(model.received()).hasSize(before); // refused before sending
    }

    @Test
    void maskingReplacesOldToolResultsWithPointersToEvidence() {
        String s = sessionWithHistory(CompactionStrategy.NONE, null);
        var report = agent.compactNow("run-c", s, CompactionStrategy.MASK);
        assertThat(report.maskedResults()).isPositive();
        assertThat(report.tokensAfter()).isLessThan(report.tokensBefore());
        assertThat(agent.activeContext(s)).filteredOn(m -> m.section().equals("masked"))
                .allSatisfy(m -> assertThat(m.content()).containsPattern("evidence E-[0-9a-f]{6}"));
        // Review finding: a replayed transcript keeps masked results masked too.
        String transcript = com.agenticsystemdesign.contextengineering.tools.SupportTools.transcript(sessions.turns(s, 0));
        assertThat(transcript).contains("portal_log result masked").doesNotContain("queue.poll");
    }

    @Test
    void aProviderSummaryThatDropsFactsGetsACaseUpdateRestatingThem() {
        String s = sessionWithHistory(CompactionStrategy.NONE, null);
        model.enqueue(ScriptedModel.compaction("The customer wants to return headphones from A2207."));
        var report = agent.compactNow("run-c", s, CompactionStrategy.PROVIDER);
        assertThat(report.strategy()).isEqualTo("PROVIDER");
        assertThat(report.survival().passed()).isFalse();
        assertThat(report.note()).contains("case update restating them");
        var context = agent.activeContext(s);
        assertThat(context.get(1).compaction()).isNotNull();
        assertThat(context.getLast().section()).isEqualTo("case-update");
        assertThat(context.getLast().content()).contains("FAILED");
    }

    @Test
    void stateSurvivesInPostgresSoANewViewRebuildsTheSameContext() {
        String s = sessionWithHistory(CompactionStrategy.NONE, null);
        var before = agent.activeContext(s);
        var reread = sessions.turns(s, 0);
        assertThat(reread).hasSize(before.size() - 1); // everything but the system prompt, which is rebuilt
        assertThat(Map.of("attempts", records.attempts("C-1042").size())).containsEntry("attempts", 1);
    }
}
