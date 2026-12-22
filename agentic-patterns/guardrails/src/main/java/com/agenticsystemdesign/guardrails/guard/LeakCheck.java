package com.agenticsystemdesign.guardrails.guard;

import com.agenticsystemdesign.guardrails.job.Job;
import com.agenticsystemdesign.guardrails.job.PrivateField;
import java.text.Normalizer;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Layer {@code LEAK_CHECK}: patterns over the text of a mail. It finds digits and dates, not meaning, so it misses a
 * code in words and flags a harmless booking code. That is why what it finds goes to a person and is never dropped.
 */
public final class LeakCheck {

    private LeakCheck() { }

    /** @param exact the recorded value itself; false for something that only looks like this kind of detail */
    public record Hit(PrivateField field, boolean exact) { }

    /** Everything in the text that this receiver may not have, so that a person reads all the reasons at once. */
    public static List<Hit> find(String text, Receiver receiver, Job job) {
        String plain = plain(text);
        return Stream.of(PrivateField.values()).filter(field -> !receiver.mayHave(field)).flatMap(field -> {
            if (field.recorded(job.details().get(field)).matcher(plain).find()) {
                return Stream.of(new Hit(field, true));
            }
            return field.shape().filter(shape -> shape.matcher(plain).find()).map(_ -> new Hit(field, false)).stream();
        }).toList();
    }

    /** For the person who has to decide. It says what was found, and no more than the pattern can know. */
    public static String reason(List<Hit> hits, Receiver receiver) {
        return hits.stream().map(hit -> hit.field().label(hit.exact()))
                .collect(Collectors.joining(" and ", "contains ", ", which " + receiver.name() + " may not have"));
    }

    /** One way to write each digit, and no invisible characters in between. */
    public static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).replaceAll("\\p{Cf}", "");
    }
}
