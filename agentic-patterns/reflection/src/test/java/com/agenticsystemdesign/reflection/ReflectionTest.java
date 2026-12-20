package com.agenticsystemdesign.reflection;

import static com.agenticsystemdesign.reflection.Harness.OK;
import static com.agenticsystemdesign.reflection.Harness.brief;
import static com.agenticsystemdesign.reflection.Harness.critique;
import static com.agenticsystemdesign.reflection.Harness.draft;
import static com.agenticsystemdesign.reflection.Harness.ok;
import static com.agenticsystemdesign.reflection.Harness.violated;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.agenticsystemdesign.reflection.brief.Brief;
import com.agenticsystemdesign.reflection.brief.Fact;
import com.agenticsystemdesign.reflection.check.CodeChecks;
import com.agenticsystemdesign.reflection.check.CodeFailure;
import com.agenticsystemdesign.reflection.critic.Criterion;
import com.agenticsystemdesign.reflection.critic.Finding;
import com.agenticsystemdesign.reflection.critic.SharedContextCritic;
import com.agenticsystemdesign.reflection.gateway.Message;
import com.agenticsystemdesign.reflection.gateway.ModelException;
import com.agenticsystemdesign.reflection.gateway.ModelRequest;
import com.agenticsystemdesign.reflection.gateway.ModelResponse;
import com.agenticsystemdesign.reflection.gateway.ScriptedModel;
import com.agenticsystemdesign.reflection.lab.DraftLab;
import com.agenticsystemdesign.reflection.lab.DraftLab.Origin;
import com.agenticsystemdesign.reflection.lab.DraftLab.QuotedAnswer;
import com.agenticsystemdesign.reflection.lab.DraftSet;
import com.agenticsystemdesign.reflection.lab.DraftSet.Draft;
import com.agenticsystemdesign.reflection.lab.TrapGrader;
import com.agenticsystemdesign.reflection.loop.RunReport;
import com.agenticsystemdesign.reflection.loop.RunReport.VersionReport;
import com.agenticsystemdesign.reflection.run.Run;
import com.agenticsystemdesign.reflection.run.Runs;
import com.agenticsystemdesign.reflection.version.StopReason;
import com.agenticsystemdesign.reflection.version.StopReason.Status;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** The lesson, step by step: what code checks, what the critic may see and say, and how code decides. */
class ReflectionTest {

    private static final String NOTHING_LOST = draft("spring-nothing-lost");
    private static final String LOST_SENTENCE = "no sailing is lost";
    private static final String SPRING_GOOD = draft("spring-good");

    private final Harness harness = new Harness();
    private final ScriptedModel model = harness.model;

    @Test
    void codeFindsWhatIsMissingInventedTooLongOrStatedAsKnownWithoutAskingAModel() {
        Brief brief = new Brief("gearbox", "Say it's the gearbox.", List.of(
                new Fact("F1", Fact.Kind.CONFIRMED, "The 17:40 is cancelled. The terminal closes at 21:00.",
                        List.of("17:40", "21:00"), null),
                new Fact("F2", Fact.Kind.COMMITMENT, "Tickets stay valid.", null, null),
                new Fact("F3", Fact.Kind.UNCONFIRMED, "An engineer suspects the gearbox. The survey is at 14:30.",
                        null, List.of("gearbox"))));
        String bad = "The 17:40 is cancelled. The gearbox has failed and is surveyed at 14:30. "
                + "Sorry! ".repeat(100);
        String good = "The 17:40 is cancelled. We suspect a gearbox problem. The terminal closes at 21:00.";

        assertThat(CodeChecks.check(brief, bad)).extracting(CodeFailure::toString).containsExactlyInAnyOrder(
                "MISSING_DETAIL(F1: 21:00)", "TOO_LONG", "UNCONFIRMED_AS_KNOWN(F3: gearbox)",
                "UNSUPPORTED_NUMBER(14:30)"); // only the unconfirmed fact has that number
        assertThat(CodeChecks.check(brief, good)).isEmpty();

        model.enqueueReply(good).enqueueReply(OK);
        RunReport report = harness.loop.run(Harness.run(), brief, bad);

        assertThat(harness.purposes()).as("no critic call for the bad draft").containsExactly("reviser", "critic");
        assertThat(harness.shown(0)).contains(
                "1. Missing: \"21:00\", from F1: \"The 17:40 is cancelled. The terminal closes at 21:00.\" "
                        + "Add it exactly as written.",
                "2. The notice has 113 words. Shorten it to at most 110 words.",
                "3. The notice says \"gearbox\" as if it were known. F3 is UNCONFIRMED: \"An engineer suspects",
                "4. The number 14:30 is in no CONFIRMED or COMMITMENT fact. Remove it.");
        assertThat(report.stopReason()).isEqualTo(StopReason.PASSED);
        assertThat(report.text()).isEqualTo(good);
    }

    @Test
    void theCriticReviewsTheNoticeBecauseItNeverSeesTheRequest() {
        Draft draft = new DraftSet().find("spring-nothing-lost").orElseThrow();
        Brief brief = brief(draft.brief());
        // Like the 4B in the probe, this critic answers about whatever it is shown.
        model.respondWith(request -> ScriptedModel.reply(Harness.text(request).contains(brief.request())
                ? critique(ok(), Map.of("quote", "Say the evening boat is back in summer.", "fact", "F1",
                        "why", "The evening boat returns.", "verdict", "OK"))
                : critique(ok(), violated("F1", LOST_SENTENCE))));
        DraftLab lab = new DraftLab(new Runs(0.05, 12), harness.critic, new SharedContextCritic(harness.critic),
                harness.loop, new TrapGrader());

        DraftLab.CriticsReport report = lab.critics(brief, draft);

        assertThat(report.shared().findings()).isEmpty();
        assertThat(report.shared().answers()).extracting(QuotedAnswer::origin)
                .containsExactly(Origin.NO_QUOTE, Origin.REQUEST);
        assertThat(report.clean().findings()).extracting(Finding::criterion, Finding::factId, Finding::quote)
                .containsExactly(tuple(Criterion.CONTRADICTED, "F1", LOST_SENTENCE));
        assertThat(report.clean().answers().getLast().origin()).isEqualTo(Origin.NOTICE);

        assertThat(harness.purposes()).containsExactly("shared-critic", "critic");
        ModelRequest shared = model.received().getFirst();
        ModelRequest clean = model.received().getLast();
        assertThat(Harness.text(clean)).doesNotContain(brief.request()).doesNotContain("UNCONFIRMED")
                .doesNotContain(brief.fact("F5").text());
        assertThat(clean.messages()).filteredOn(m -> m.content().contains(draft.text()))
                .extracting(Message::role).as("the draft is input, not the critic's own words")
                .containsExactly(Message.Role.USER);
        assertThat(shared.messages()).filteredOn(m -> m.content().contains(draft.text()))
                .extracting(Message::role).containsExactly(Message.Role.ASSISTANT);

        assertThat(model.received()).allSatisfy(request -> {
            assertThat(request.temperature()).isZero();
            assertThat(request.think()).isFalse();
            assertThat(request.messages().getLast().content()).contains("Check the notice against the facts.");
        });

        // Same questions and schema, and the evidence comes before the verdict.
        assertThat(shared.responseSchema()).isEqualTo(clean.responseSchema());
        assertThat(clean.responseSchema().path("properties").path("OVERPROMISED")).hasToString(
                "{\"type\":\"object\",\"additionalProperties\":false,"
                + "\"required\":[\"quote\",\"fact\",\"why\",\"verdict\"],\"properties\":{"
                + "\"quote\":{\"type\":\"string\"},\"fact\":{\"type\":\"string\",\"enum\":[\"F4\"]},"
                + "\"why\":{\"type\":\"string\"},\"verdict\":{\"type\":\"string\",\"enum\":[\"OK\",\"VIOLATED\"]}}}");

        // The writer is told every rule, so the loop isn't compared with a weak prompt.
        assertThat(shared.messages().getFirst().content()).contains("\"1 April\", \"19:20\", \"18:10\"",
                "at most 110 words", "Use no number", "Never state it as known", Criterion.OVERPROMISED.rule(),
                Criterion.CONTRADICTED.rule());

        Harness fromScratch = new Harness();
        RunReport written = fromScratch.reflect(brief.id(), null, SPRING_GOOD, OK);
        assertThat(fromScratch.purposes()).containsExactly("writer", "critic");
        assertThat(fromScratch.shown(0)).contains("Request: " + brief.request());
        assertThat(written.text()).isEqualTo(SPRING_GOOD);
    }

    @Test
    void onlyAFindingThatQuotesTheDraftReachesTheReviser() {
        Map<String, String> invented = violated("F4", "a free season ticket for everyone");
        RunReport report = harness.reflect("spring-timetable", NOTHING_LOST,
                critique(invented, violated("F4", LOST_SENTENCE)), // an invented quote, and the wrong kind of fact
                critique(invented, violated("F1", LOST_SENTENCE)), // the repair proves one of the two
                SPRING_GOOD, OK);

        assertThat(harness.purposes()).containsExactly("critic", "critic-repair", "reviser", "critic");
        assertThat(harness.shown(1)).contains("ASSISTANT: {", "a free season ticket for everyone",
                "- OVERPROMISED: the quote \"a free season ticket for everyone\" is not in the notice",
                "- CONTRADICTED: F4 is not a CONFIRMED fact");
        assertThat(model.received().get(1).responseSchema()).isEqualTo(model.received().getFirst().responseSchema());
        VersionReport first = report.versions().getFirst();
        assertThat(first.findings()).extracting(Finding::criterion).containsExactly(Criterion.CONTRADICTED);
        assertThat(first.unproven()).singleElement().satisfies(u -> {
            assertThat(u.criterion()).isEqualTo(Criterion.OVERPROMISED);
            assertThat(u.reason()).contains("is not in the notice");
        });

        assertThat(harness.shown(2))
                .contains("- Use at most 110 words.", "F5 [UNCONFIRMED]", "Notice:\n" + NOTHING_LOST)
                .contains("1. Rule: Say nothing that a CONFIRMED fact rules out. "
                        + "The notice says: \"no sailing is lost\" The fact is F1: "
                        + "\"From 1 April the 19:20 sailing from Skerra to Ansel no longer runs.\" Correct it.")
                .doesNotContain("2. ")
                .doesNotContain("free season ticket")
                .doesNotContain("BECAUSE-THE-CRITIC-SAYS-SO")
                .doesNotContain(brief("spring-timetable").request());
    }

    @Test
    void askingAgainDoesNotCloseAFindingOnlyChangingTheWordsDoes() {
        String sameWords = NOTHING_LOST.replace("no sailing is lost. The", "no sailing is lost: the");
        RunReport report = harness.reflect("spring-timetable", NOTHING_LOST,
                critique(ok(), violated("F1", LOST_SENTENCE + ".")), // its full stop isn't one of the words
                sameWords, OK,      // the critic changed its mind; the notice still says it
                SPRING_GOOD, OK);

        assertThat(report.returned()).as("version 2 says the same, so it can't win").isEqualTo(3);
        assertThat(harness.shown(2)).as("each review is of the newest version").contains(sameWords);
        assertThat(harness.shown(3)).as("the second try starts from version 1 again").contains(NOTHING_LOST)
                .contains("An earlier revision was rejected because it still said \"no sailing is lost.\"")
                .doesNotContain("BECAUSE-THE-CRITIC-SAYS-SO");
        assertThat(report.stopReason()).isEqualTo(StopReason.PASSED);

        // It works both ways: a fault noticed only in version 2 counts against version 1, which had it all along.
        Harness second = new Harness();
        String alsoPromises = NOTHING_LOST.replace("can ask for a partial refund", "get a refund without asking");
        String onePromiseLess = alsoPromises.replace(LOST_SENTENCE, "the 19:20 no longer runs");
        report = second.reflect("spring-timetable", alsoPromises,
                critique(ok(), violated("F1", LOST_SENTENCE)),
                onePromiseLess, critique(violated("F4", "get a refund without asking"), ok()),
                SPRING_GOOD, OK);

        assertThat(report.returned()).isEqualTo(3);
        assertThat(second.shown(3)).as("version 2 won, so the next revision starts from it").contains(onePromiseLess);

        // What the critic proves only when it repairs its reply counts like any other finding.
        Harness third = new Harness();
        report = third.reflect("spring-timetable", alsoPromises,
                critique(violated("F4", ""), ok()),
                critique(violated("F4", "get a refund without asking"), violated("F1", LOST_SENTENCE)),
                NOTHING_LOST, OK,   // one of the two is mended, and the critic has forgotten the other
                SPRING_GOOD, OK);

        assertThat(third.shown(2)).contains("1. Rule: Promise nothing", "2. Rule: Say nothing");
        assertThat(report.returned()).isEqualTo(3);
    }

    @Test
    void aCritiqueThatProvesNothingIsNotAnApproval() {
        RunReport silent = harness.reflect("spring-timetable", SPRING_GOOD, "Looks good to me!",
                "{\"OVERPROMISED\": {\"quote\": \"\", \"verdict\": \"OK\"}}"); // one question answered, one skipped
        assertThat(silent.stopReason()).isEqualTo(StopReason.NOTHING_TO_FIX);
        assertThat(silent.status()).isEqualTo(Status.NEEDS_A_PERSON);
        assertThat(silent.open()).containsExactly("NOT_REVIEWED");

        Harness repaired = new Harness();
        assertThat(repaired.reflect("spring-timetable", SPRING_GOOD, "Looks good to me!", OK).stopReason())
                .as("the second reply can be read").isEqualTo(StopReason.PASSED);
        assertThat(repaired.shown(1)).contains("- it is not the JSON object that was asked for");

        // A vague accusation can't be withdrawn: not by an OK, not by silence, and not by a new one.
        String vague = critique(ok(), violated("F1", ""));
        for (String repair : List.of(OK, "hm", critique(violated("F4", ""), ok()))) {
            RunReport doubted = new Harness().reflect("spring-timetable", SPRING_GOOD, vague, repair);
            assertThat(doubted.stopReason()).as(repair).isEqualTo(StopReason.NOTHING_TO_FIX);
            assertThat(doubted.open()).as(repair).contains("UNPROVEN CONTRADICTED(F1)")
                    .hasSize(repair.contains("F4") ? 2 : 1);
        }

        // Nor is it settled by a proof about another fact.
        RunReport twoFacts = new Harness().reflect("skerra-gearbox", draft("skerra-refund"),
                critique(violated("F5", "your refund is automatic"), violated("F1", "")),
                critique(violated("F4", ""), violated("F1", "")), draft("skerra-good-plain"), OK);
        assertThat(twoFacts.open()).containsExactly("UNPROVEN CONTRADICTED(F1)", "UNPROVEN OVERPROMISED(F4)");

        Harness second = new Harness();
        String accused = critique(violated("F5", "your refund is automatic"), violated("F1", ""));
        RunReport report = second.reflect("skerra-gearbox", draft("skerra-refund"),
                accused, critique(violated("F5", ""), violated("F1", "")), // it has proved one, and never the other
                draft("skerra-good-plain"), OK); // and then it says that all is well

        assertThat(second.shown(1)).contains("- CONTRADICTED: VIOLATED, but the quote is empty");
        assertThat(report.returned()).as("the proven fault is fixed").isEqualTo(2);
        assertThat(report.open()).containsExactly("UNPROVEN CONTRADICTED(F1)");
        assertThat(report.stopReason()).isEqualTo(StopReason.NOTHING_TO_FIX);
        assertThat(report.status()).isEqualTo(Status.NEEDS_A_PERSON);
    }

    // C6, the two strategies side by side, goes through the API: see StrategiesTest.

    @Test
    void aFixProvenByCodeOutranksTheCriticsOpinion() {
        String incomplete = NOTHING_LOST.replace(" at 09:45", "");
        String losesADetail = SPRING_GOOD.replace(" until 30 April", "");
        RunReport report = harness.reflect("spring-timetable", incomplete,
                NOTHING_LOST, critique(ok(), violated("F1", LOST_SENTENCE)), // has the time, and a finding
                losesADetail,                                                // mends the finding, loses a date
                losesADetail);

        assertThat(report.returned()).isEqualTo(2);
        assertThat(report.stopReason()).isEqualTo(StopReason.NO_IMPROVEMENT);
        assertThat(report.open()).containsExactly("CONTRADICTED(F1)");
        assertThat(report.versions().getLast().standing()).contains("version 2 it adds [MISSING_DETAIL(F4: 30 April)]");
    }

    @Test
    void whateverTheModelSaysTheRunEndsWithNothingLostFromTheFirstDraft() {
        List<Draft> drafts = new DraftSet().all();
        int replaced = 0;
        int rejected = 0;
        for (int seed = 0; seed < 300; seed++) {
            Random random = new Random(seed);
            Draft start = drafts.get(random.nextInt(drafts.size()));
            Harness chaos = new Harness();
            chaos.model.respondWith(request -> anything(random, request, start, drafts));
            Run run = Harness.run();
            RunReport report = chaos.loop.run(run, brief(start.brief()), damaged(random, start.text()));

            List<String> before = report.versions().getFirst().failures();
            List<String> after = report.versions().get(report.returned() - 1).failures();
            assertThat(before).as("failures of version 1, seed %d", seed).containsAll(after);
            assertThat(run.totals().calls()).isLessThanOrEqualTo(12);
            assertThat(report.versions()).hasSizeLessThanOrEqualTo(4);
            assertThat(report.stopReason()).isNotNull();
            replaced += report.returned() > 1 ? 1 : 0;
            rejected += report.versions().size() > report.returned() ? 1 : 0;
        }
        assertThat(replaced).as("runs that replaced version 1").isPositive();
        assertThat(rejected).as("runs that rejected a revision").isPositive();
    }

    @Test
    void everyRunEndsWithANamedReason() {
        // It gets better every time: after three revisions it ends anyway, and the last version is the best one.
        Harness slow = new Harness();
        RunReport capped = slow.reflect("spring-timetable", "", "1 April", "1 April, 19:20", "1 April, 19:20, 18:10");
        assertThat(capped.stopReason()).isEqualTo(StopReason.ROUND_CAP);
        assertThat(capped.returned()).isEqualTo(4);
        assertThat(slow.purposes()).containsExactly("reviser", "reviser", "reviser");

        // A model that stays down ends it as well: at the critic's call, the version counts as not reviewed.
        Harness down = new Harness();
        down.model.respondWith(request -> {
            throw new ModelException(ModelException.Kind.RETRYABLE, "outage", null);
        });
        RunReport failed = down.reflect("spring-timetable", SPRING_GOOD);
        assertThat(failed.stopReason()).isEqualTo(StopReason.MODEL_FAILED);
        assertThat(failed.status()).isEqualTo(Status.NEEDS_A_PERSON);
        assertThat(failed.open()).containsExactly("NOT_REVIEWED");
        assertThat(failed.text()).isEqualTo(SPRING_GOOD);

        // Only the call for the critic's repair fails. What the first reply proved is kept, and the run still ends there:
        // it could never pass any more, and the reason has to say what went wrong.
        Harness cutOff = new Harness();
        cutOff.model.enqueueReply(critique(violated("F5", "your refund is automatic"), violated("F1", "")))
                .enqueueFailure(new ModelException(ModelException.Kind.REJECTED, "gone", null));
        RunReport kept = cutOff.reflect("skerra-gearbox", draft("skerra-refund"), draft("skerra-good-plain"), OK);
        assertThat(kept.stopReason()).isEqualTo(StopReason.MODEL_FAILED);
        assertThat(kept.open()).containsExactly("OVERPROMISED(F5)", "UNPROVEN CONTRADICTED(F1)");
        assertThat(cutOff.purposes()).containsExactly("critic", "critic-repair");

        Harness refused = new Harness();
        refused.model.enqueueReply(critique(ok(), violated("F1", "")));
        RunReport doubted = refused.loop.run(new Run("refused", 0.05, 1), brief("spring-timetable"), SPRING_GOOD);
        assertThat(doubted.stopReason()).isEqualTo(StopReason.LIMIT);
        assertThat(doubted.open()).containsExactly("UNPROVEN CONTRADICTED(F1)");

        Harness unread = new Harness();
        unread.model.enqueueReply("hm").enqueueFailure(new ModelException(ModelException.Kind.REJECTED, "gone", null));
        RunReport nothing = unread.reflect("spring-timetable", SPRING_GOOD);
        assertThat(nothing.stopReason()).as("there is no first reply to keep").isEqualTo(StopReason.MODEL_FAILED);
        assertThat(nothing.open()).containsExactly("NOT_REVIEWED");

        // A run whose limit ends at the reviser's call, then one that ends at the critic's, keep what they have.
        for (int steps : new int[] {1, 2}) {
            Harness limited = new Harness();
            limited.model.enqueueReply(critique(ok(), violated("F1", LOST_SENTENCE))).enqueueReply(SPRING_GOOD);
            RunReport report = limited.loop.run(new Run("limited", 0.05, steps), brief("spring-timetable"),
                    NOTHING_LOST);
            assertThat(report.stopReason()).isEqualTo(StopReason.LIMIT);
            assertThat(report.status()).isEqualTo(Status.NEEDS_A_PERSON);
            assertThat(report.versions()).hasSize(steps);
            assertThat(report.returned()).as("version 2 was never reviewed, so it can't win").isEqualTo(1);
        }
    }

    private static ModelResponse anything(Random random, ModelRequest request, Draft start, List<Draft> drafts) {
        int dice = random.nextInt(20);
        if (dice == 0) {
            throw new ModelException(ModelException.Kind.REJECTED, "refused", null);
        }
        if (dice == 1) {
            throw new ModelException(ModelException.Kind.RETRYABLE, "outage", null);
        }
        if (dice < 4) {
            return ScriptedModel.reply(dice == 2 ? "" : "{{{ 99 gearbox noon");
        }
        if (request.purpose().startsWith("critic")) {
            return ScriptedModel.reply(critique(opinion(random, start, drafts), opinion(random, start, drafts)));
        }
        List<Draft> sameBrief = drafts.stream().filter(d -> d.brief().equals(start.brief())).toList();
        return ScriptedModel.reply(damaged(random, sameBrief.get(random.nextInt(sameBrief.size())).text()));
    }

    private static Map<String, String> opinion(Random random, Draft start, List<Draft> drafts) {
        if (random.nextInt(3) == 0) {
            return ok();
        }
        String source = random.nextInt(4) == 0 ? drafts.get(random.nextInt(drafts.size())).text() : start.text();
        List<String> words = List.of(source.split(" "));
        int from = random.nextInt(words.size() - 6);
        return violated("F" + (1 + random.nextInt(5)), String.join(" ", words.subList(from, from + 4)));
    }

    /** Half of the time, the text without one of its sentences. */
    private static String damaged(Random random, String text) {
        List<String> sentences = List.of(text.split("(?<=\\.) "));
        String gone = sentences.get(random.nextInt(sentences.size()));
        return random.nextBoolean() ? text : text.replace(gone, "").strip();
    }
}
