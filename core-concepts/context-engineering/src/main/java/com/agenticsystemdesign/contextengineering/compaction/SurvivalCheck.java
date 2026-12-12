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

    /** "return was created", "return has been created", "created the return", "return R-1234": a claim of success. */
    private static final Pattern CLAIMS_CREATED = Pattern.compile(
            "(?<!no )(?<!not )\\breturn (?:has been |was |is )?(?:successfully )?created|\\bcreated (?:a|the) return"
                    + "|\\breturn (?:reference )?R-[A-Z0-9]{4,}", Pattern.CASE_INSENSITIVE);
    private static final Pattern MENTIONS_DAMAGE = Pattern.compile(
            "damag|broken|faulty|defect|not work|never work|doesn't work|does not work|dead on arrival|silent",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MENTIONS_FAILURE = Pattern.compile(
            "fail|not created|no return|wasn't created|was not created|couldn't|could not|unverified|not verified|rejected",
            Pattern.CASE_INSENSITIVE);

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

    public Result check(String summary, String customerId, List<String> orderIds) {
        String text = summary == null ? "" : summary;
        List<Fact> facts = new ArrayList<>();
        for (String id : orderIds) {
            facts.add(new Fact("order " + id + " is named", text.toUpperCase(Locale.ROOT).contains(id)));
            if (records.hasDamageReport(customerId, id)) {
                facts.add(new Fact("damage on arrival reported for " + id, MENTIONS_DAMAGE.matcher(text).find()));
            }
        }
        List<ReturnAttempt> attempts = records.attempts(customerId).stream()
                .filter(a -> orderIds.contains(a.orderId())).toList();
        boolean anyCreated = attempts.stream().anyMatch(a -> a.outcome().equals("CREATED"));
        for (ReturnAttempt a : attempts) {
            // A created return survives if the summary names its reference (the portal's own id) or says it was
            // created. Phrasing alone missed "return ticket R-3AE758 is open" (README, live run).
            Matcher ref = REFERENCE.matcher(a.detail());
            boolean survived = a.outcome().equals("CREATED")
                    ? (ref.find() && text.contains(ref.group())) || CLAIMS_CREATED.matcher(text).find()
                    : MENTIONS_FAILURE.matcher(text).find();
            facts.add(new Fact("return attempt %d %s".formatted(a.id(), a.outcome().equals("CREATED")
                    ? "created a return" : "failed: no return created"), survived));
        }
        List<String> contradictions = new ArrayList<>();
        if (!anyCreated && CLAIMS_CREATED.matcher(text).find()) {
            contradictions.add("says a return was created, but the portal has no created return for "
                    + String.join(", ", orderIds));
        }
        List<String> missing = facts.stream().filter(f -> !f.survived()).map(Fact::fact).toList();
        return new Result(facts, missing, contradictions);
    }
}
