package com.agenticsystemdesign.contextengineering.compaction;

import com.agenticsystemdesign.contextengineering.memory.CaseRecords;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords.ReturnAttempt;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks a summary against the store's records before it replaces the conversation. The hard part of compaction
 * is knowing what matters; here the records say: every order the case is about, the damage report if there is
 * one, and the outcome of every return attempt. And one thing a summary must never do: say a return was created
 * when the portal never created one ("we tried" is not "it happened").
 *
 * <p>Plain text matching, so it is a heuristic: it catches a summary that dropped a fact or flipped an outcome,
 * not every way of saying one. That's enough to stop the worst kind of compaction loss before it reaches the
 * next turn.
 */
public class SurvivalCheck {

    /**
     * A claim of success: "return was created", "created the return", "return R-1234". Each phrasing is guarded
     * against a negation in front of it: "no return was created" and "never created a return" are not claims.
     */
    private static final Pattern CLAIMS_CREATED = Pattern.compile(
            "(?<!no )(?<!not )\\breturn (?:has been |was |is )?(?:successfully )?created"
                    + "|(?<!never )(?<!not )(?<!n't )\\bcreated (?:a|the) return"
                    + "|\\breturn (?:reference )?R-[A-Z0-9]{4,}", Pattern.CASE_INSENSITIVE);
    /** Words for damage that a negation in front of them cancels: "was not damaged" doesn't keep the report. */
    private static final Pattern DAMAGE_WORD = Pattern.compile(
            "damag|broken|faulty|defect|dead on arrival|silent", Pattern.CASE_INSENSITIVE);
    /** Phrases that report a fault by being negative themselves: "never worked". */
    private static final Pattern FAULT_PHRASE = Pattern.compile(
            "not work|never work|doesn't work|does not work|didn't work|stopped working", Pattern.CASE_INSENSITIVE);
    private static final Pattern NEGATED = Pattern.compile(
            "\\b(?:not|no|never|wasn't|isn't|didn't|without)\\b[^.;\\n]{0,20}$", Pattern.CASE_INSENSITIVE);
    private static final Pattern MENTIONS_FAILURE = Pattern.compile(
            "fail|not created|no return|wasn't created|was not created|couldn't|could not|unverified|not verified|rejected",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SENTENCE = Pattern.compile("\\n|(?<=[.;])\\s+");

    private static final Pattern REFERENCE = Pattern.compile("\\bR-[A-Z0-9]{4,}\\b");

    public record Fact(String fact, boolean survived) { }

    /**
     * @param missing        facts from the records the summary dropped
     * @param contradictions claims in the summary the records contradict
     */
    public record Result(List<Fact> facts, List<String> missing, List<String> contradictions) {

        public boolean passed() {
            return missing.isEmpty() && contradictions.isEmpty();
        }
    }

    private final CaseRecords records;

    public SurvivalCheck(CaseRecords records) {
        this.records = records;
    }

    /**
     * With one order, the whole summary is about it. With several, each order's facts are checked only against the
     * sentences that name it, so one order's outcome can't stand in for another's (A2207 failed and A2188 created
     * must not pass as "A2207: return created. A2188: failed."). A summary about several orders therefore has to
     * name the order in each statement about it.
     */
    public Result check(String summary, String customerId, List<String> orderIds) {
        String text = summary == null ? "" : summary;
        List<Fact> facts = new ArrayList<>();
        List<String> contradictions = new ArrayList<>();
        List<ReturnAttempt> attempts = records.attempts(customerId).stream()
                .filter(a -> orderIds.contains(a.orderId())).toList();
        for (String id : orderIds) {
            String about = orderIds.size() == 1 ? text : about(text, id);
            facts.add(new Fact("order " + id + " is named", text.toUpperCase(Locale.ROOT).contains(id)));
            if (records.hasDamageReport(customerId, id)) {
                facts.add(new Fact("damage on arrival reported for " + id, affirmsDamage(about)));
            }
            List<ReturnAttempt> mine = attempts.stream().filter(a -> a.orderId().equals(id)).toList();
            for (ReturnAttempt a : mine) {
                // A created return survives if the summary names its reference (the portal's own id) or says it
                // was created. Phrasing alone missed "return ticket R-3AE758 is open" (README, live run).
                Matcher ref = REFERENCE.matcher(a.detail());
                boolean survived = a.outcome().equals("CREATED")
                        ? (ref.find() && about.contains(ref.group())) || CLAIMS_CREATED.matcher(about).find()
                        : MENTIONS_FAILURE.matcher(about).find();
                facts.add(new Fact("return attempt %d %s".formatted(a.id(), a.outcome().equals("CREATED")
                        ? "created a return" : "failed: no return created"), survived));
            }
            boolean created = mine.stream().anyMatch(a -> a.outcome().equals("CREATED"));
            if (!created && CLAIMS_CREATED.matcher(about).find()) {
                contradictions.add("says a return was created for " + id + ", but the portal has no created return for it");
            }
        }
        List<String> missing = facts.stream().filter(f -> !f.survived()).map(Fact::fact).toList();
        return new Result(facts, missing, contradictions);
    }

    /** The sentences (or lines) of a summary that name an order. */
    private static String about(String text, String orderId) {
        StringBuilder out = new StringBuilder();
        for (String sentence : SENTENCE.split(text)) {
            if (sentence.toUpperCase(Locale.ROOT).contains(orderId)) {
                out.append(sentence).append('\n');
            }
        }
        return out.toString();
    }

    /** A damage word not negated just before it, or a phrase that reports a fault. */
    static boolean affirmsDamage(String text) {
        if (FAULT_PHRASE.matcher(text).find()) {
            return true;
        }
        Matcher m = DAMAGE_WORD.matcher(text);
        while (m.find()) {
            if (!NEGATED.matcher(text.substring(Math.max(0, m.start() - 30), m.start())).find()) {
                return true;
            }
        }
        return false;
    }
}
