package com.agenticsystemdesign.personalassistant.memory;

import com.agenticsystemdesign.personalassistant.gateway.TokenEstimator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the memory job may write into the profile. Guarantee: <b>the profile changes only for a lasting change the
 * user stated, and stays small</b>. The model proposes; these rules decide, so a model that over-reads a conversation
 * can't rewrite who the user is:
 * <ul>
 *   <li>the update's evidence must appear verbatim (ignoring case and spacing) in one of the user's own messages in
 *       the task, not in the assistant's text or a web page: otherwise it is refused;</li>
 *   <li>only a {@code LASTING} change reaches the profile; a {@code TEMPORARY} one ("visiting Boston next week" is not
 *       "moved to Boston") becomes a note;</li>
 *   <li>the profile's estimated tokens must stay within its budget (it is loaded into every call): a fact that
 *       doesn't fit becomes a note too, so the profile never grows into the one big memory file.</li>
 * </ul>
 * Pure: the job applies the outcomes (a changed value closes the old row and opens a new one).
 */
public final class ProfileRules {

    public enum Change { LASTING, TEMPORARY }

    /** An update the model proposed. */
    public record Proposal(String key, String value, String evidence, Change change) { }

    public enum Verdict { PROFILE, NOTE, UNCHANGED, REFUSED }

    /** What happens to one proposal; {@code key} is normalised to snake_case. */
    public record Outcome(Verdict verdict, String key, String value, String evidence, String reason) { }

    private final int profileTokens;

    public ProfileRules(int profileTokens) {
        this.profileTokens = profileTokens;
    }

    /**
     * One outcome per proposal, in order; each sees the profile as the ones before it left it.
     *
     * @param userMessages the user's messages in the task (the only place evidence may come from)
     * @param current      the current profile, key to value
     */
    public List<Outcome> review(List<Proposal> proposals, List<String> userMessages, Map<String, String> current) {
        Map<String, String> profile = new LinkedHashMap<>(current);
        List<Outcome> outcomes = new ArrayList<>();
        for (Proposal p : proposals) {
            Outcome outcome = decide(p, userMessages, profile);
            if (outcome.verdict() == Verdict.PROFILE) {
                profile.put(outcome.key(), outcome.value());
            }
            outcomes.add(outcome);
        }
        return outcomes;
    }

    private Outcome decide(Proposal p, List<String> userMessages, Map<String, String> profile) {
        String key = snakeCase(p.key());
        String value = p.value() == null ? "" : p.value().strip();
        if (key.isEmpty() || value.isEmpty()) {
            return new Outcome(Verdict.REFUSED, key, value, p.evidence(), "no key or value");
        }
        if (!saidByUser(p.evidence(), userMessages)) {
            return new Outcome(Verdict.REFUSED, key, value, p.evidence(), "the user never said this");
        }
        if (!quoteNamesValue(p.evidence(), value)) {
            return new Outcome(Verdict.REFUSED, key, value, p.evidence(), "the quote doesn't say this value");
        }
        if (p.change() != Change.LASTING) {
            return new Outcome(Verdict.NOTE, key, value, p.evidence(), "temporary");
        }
        String old = profile.get(key);
        if (value.equalsIgnoreCase(old)) {
            return new Outcome(Verdict.UNCHANGED, key, value, p.evidence(), "already in the profile");
        }
        Map<String, String> after = new LinkedHashMap<>(profile);
        after.put(key, value);
        if (tokens(after) > profileTokens) {
            return new Outcome(Verdict.NOTE, key, value, p.evidence(), "over the profile's token budget");
        }
        return new Outcome(Verdict.PROFILE, key, value, p.evidence(), old == null ? "new" : "was " + old);
    }

    /** {@code "Home City"}, {@code "homeCity"} and {@code "home-city"} are all {@code home_city}. */
    public static String snakeCase(String key) {
        if (key == null) {
            return "";
        }
        String split = key.strip().replaceAll("([a-z0-9])([A-Z])", "$1_$2");
        return split.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
    }

    /** The quote, without wrapping quotes or end punctuation, is in one of the messages (case and spacing aside). */
    public static boolean saidByUser(String evidence, List<String> userMessages) {
        String quote = normalise(evidence == null ? "" : evidence.replaceAll("^[\\s\"'“”]+|[\\s\"'“”.!?,]+$", ""));
        return !quote.isEmpty() && userMessages.stream().anyMatch(m -> normalise(m).contains(quote));
    }

    /**
     * The quote backs this value: every word of three letters or more in the value is in the quote ("Boston" in "We
     * moved to Boston"), or a short value appears whole. A true quote with someone else's value ("I moved" for Paris)
     * backs nothing.
     */
    public static boolean quoteNamesValue(String evidence, String value) {
        String quote = normalise(evidence == null ? "" : evidence);
        List<String> words = java.util.Arrays.stream(normalise(value).split("[^\\p{L}\\p{N}]+"))
                .filter(w -> w.length() >= 3).toList();
        return words.isEmpty() ? quote.contains(normalise(value)) : words.stream().allMatch(quote::contains);
    }

    /** One profile line as the context shows it ({@code key: value}). */
    public static int tokens(String key, String value) {
        return TokenEstimator.estimate(key + ": " + value) + 1;
    }

    private static int tokens(Map<String, String> profile) {
        return profile.entrySet().stream().mapToInt(e -> tokens(e.getKey(), e.getValue())).sum();
    }

    private static String normalise(String text) {
        return text.replace('’', '\'').toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
    }
}
