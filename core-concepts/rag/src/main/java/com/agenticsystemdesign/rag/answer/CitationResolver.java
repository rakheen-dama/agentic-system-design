package com.agenticsystemdesign.rag.answer;

import com.agenticsystemdesign.rag.answer.Answer.Citation;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The model writes labels; the server decides what they point to. Every label in the answer text and in the
 * evidence is looked up in the sources the server itself put in the prompt. A label that isn't there (made up, or
 * remembered from another answer) is taken out of the text and reported, so a shown citation always opens a
 * passage the model actually read. Each evidence quote is checked against its source's text: a quote that isn't
 * there is reported as unverified, not silently trusted.
 */
public final class CitationResolver {

    /** "[S1]", "[D2]", and the lists small models write: "[S1, S3]". */
    private static final Pattern BRACKET = Pattern.compile("\\[\\s*([SD]\\d+(?:\\s*[,;]\\s*[SD]\\d+)*)\\s*]");

    private CitationResolver() { }

    /** One piece of evidence as the model wrote it. */
    public record Quote(String source, String quote) { }

    public record Resolved(String text, List<Citation> citations, List<String> droppedLabels,
                           List<String> unverifiedQuotes) { }

    public static Resolved resolve(String answerText, List<Quote> evidence, List<Source> sources) {
        Map<String, Source> byLabel = sources.stream().collect(Collectors.toMap(Source::label, Function.identity()));
        Set<String> cited = new LinkedHashSet<>();
        Set<String> dropped = new LinkedHashSet<>();

        Matcher m = BRACKET.matcher(answerText);
        StringBuilder text = new StringBuilder();
        while (m.find()) {
            List<String> kept = new ArrayList<>();
            for (String label : m.group(1).split("\\s*[,;]\\s*")) {
                if (byLabel.containsKey(label)) {
                    kept.add(label);
                    cited.add(label);
                } else {
                    dropped.add(label);
                }
            }
            m.appendReplacement(text, kept.isEmpty() ? "" : Matcher.quoteReplacement("[" + String.join(", ", kept)
                    + "]"));
        }
        m.appendTail(text);

        List<String> unverified = new ArrayList<>();
        for (Quote q : evidence) {
            Source source = byLabel.get(q.source());
            if (source == null) {
                dropped.add(q.source());
            } else {
                cited.add(q.source());
                String quote = normalise(q.quote());
                if (quote.isEmpty() || !normalise(source.text()).contains(quote)) {
                    unverified.add(q.source() + ": \"" + q.quote() + "\"");
                }
            }
        }
        // Citations in the order the sources were shown to the model (S1 before S3), not the order cited.
        List<Citation> citations = sources.stream().filter(s -> cited.contains(s.label())).map(Source::citation)
                .toList();
        return new Resolved(tidy(text.toString()), citations, List.copyOf(dropped), unverified);
    }

    /**
     * Whitespace runs as one space, backticks (inline code and code fences) dropped, case ignored: the model may
     * re-wrap a line or quote a command without its code block, but not change a word. Found in the first live run,
     * where every true quote of a runbook step was flagged because its fence was left out. Nothing else is dropped,
     * and a quote that is empty once normalised (only backticks) is not evidence.
     */
    static String normalise(String s) {
        return s.replace("<\\/", "</").replace("`", "").strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** Removing a label can leave " ." or a double space behind. */
    private static String tidy(String s) {
        return s.replaceAll("[ \\t]+([.,;:])", "$1").replaceAll("[ \\t]{2,}", " ").strip();
    }
}
