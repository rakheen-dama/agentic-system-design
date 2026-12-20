package com.agenticsystemdesign.reflection.check;

import com.agenticsystemdesign.reflection.brief.Brief;
import com.agenticsystemdesign.reflection.brief.Fact;
import com.agenticsystemdesign.reflection.check.CodeFailure.Kind;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Everything about a notice that code can check, so that no model is asked. It runs before the critic, and its word
 * outranks the critic's.
 *
 * <p>The checks are literal. "Forty" passes as no number at all, and a hedge counts wherever it stands in the sentence:
 * "The suspected gearbox fault is now confirmed" passes too. The README lists what this misses.
 */
public final class CodeChecks {

    public static final int MAX_WORDS = 110;

    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[:.,]\\d+)*");

    /** One of these in a sentence makes what it says a suspicion. "May" after a number is the month. */
    private static final Pattern HEDGE = Pattern.compile(
            "\\b(suspect(s|ed)?|might|could|possib(le|ly)|probabl[ey]|expect(s|ed)?|suggests?|hopes?|if|unconfirmed"
            + "|unknown|undecided|under review|investigat\\w+|checking)\\b"
            + "|(?<!\\d )\\bmay\\b"
            + "|\\b(not|no|cannot|can't|nothing)\\b[^.]*\\b(know|known|confirm|confirmed|confirmation|decided|certain"
            + "|sure|promise)\\b");

    private CodeChecks() { }

    /** Every failure, each once, in a fixed order. An empty or cut-off notice needs no rule: it misses details. */
    public static Set<CodeFailure> check(Brief brief, String notice) {
        Set<CodeFailure> failures = new LinkedHashSet<>();
        for (Fact fact : brief.facts()) {
            for (String detail : fact.mustAppear()) {
                if (!Texts.hasWords(notice, detail)) {
                    failures.add(new CodeFailure(Kind.MISSING_DETAIL, fact.id(), detail));
                }
            }
        }
        if (Texts.countWords(notice) > MAX_WORDS) {
            failures.add(new CodeFailure(Kind.TOO_LONG, null, null));
        }
        for (Fact fact : brief.facts()) {
            for (String word : fact.subject()) {
                if (Texts.sentences(notice).stream()
                        .anyMatch(s -> Texts.hasWords(s, word) && !HEDGE.matcher(s).find())) {
                    failures.add(new CodeFailure(Kind.UNCONFIRMED_AS_KNOWN, fact.id(), word));
                }
            }
        }
        Set<String> supported = brief.usableFacts().stream().flatMap(f -> numbers(f.text()).stream())
                .collect(Collectors.toSet());
        for (String number : numbers(notice)) {
            if (!supported.contains(number)) {
                failures.add(new CodeFailure(Kind.UNSUPPORTED_NUMBER, null, number));
            }
        }
        return Collections.unmodifiableSet(failures);
    }

    private static Set<String> numbers(String text) {
        return NUMBER.matcher(text).results().map(MatchResult::group)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
