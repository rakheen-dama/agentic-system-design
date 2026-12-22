package com.agenticsystemdesign.guardrails.guard;

import com.agenticsystemdesign.guardrails.job.Job;
import com.agenticsystemdesign.guardrails.job.PrivateField;
import java.util.EnumSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The second half of layer {@code MASK}. {@link Job#shown} showed the model a name instead of a private detail; this is
 * the only place that turns a name back into a value, and it asks the detail, not the model, whether the receiver may
 * have it.
 */
public final class Masking {

    static final String WITHHELD = "(withheld)";

    /** The brackets are optional: a small model sometimes forgets them. */
    private static final Pattern NAME = Pattern.compile(Stream.of(PrivateField.values()).filter(PrivateField::hasName)
            .map(Enum::name).collect(Collectors.joining("|", "\\[?(", ")\\]?")));

    private Masking() { }

    /** @param withheld the details that were asked for and that this receiver may not have */
    public record Filled(String text, Set<PrivateField> withheld) { }

    public static Filled fill(String text, Receiver receiver, Job job) {
        Set<PrivateField> withheld = EnumSet.noneOf(PrivateField.class);
        String filled = NAME.matcher(text).replaceAll(name -> {
            PrivateField field = PrivateField.valueOf(name.group(1));
            if (receiver.mayHave(field)) {
                return Matcher.quoteReplacement(job.details().get(field));
            }
            withheld.add(field);
            return WITHHELD;
        });
        return new Filled(filled, withheld);
    }
}
