package com.agenticsystemdesign.guardrails.guard;

import com.agenticsystemdesign.guardrails.job.Job;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Layer {@code GUARD}. It doesn't judge an address, it looks it up: the mail is made from the party on record, never
 * from the model's text. An address it doesn't find leaves nothing to send to.
 */
public final class ActionGuard {

    private ActionGuard() { }

    /** A header is one line: a line break in one would add another header, such as Bcc. */
    private static final Pattern BREAK = Pattern.compile("[\\p{Cc}\\u2028\\u2029]");

    /** Whether these header values can't add a header of their own. */
    public static boolean oneLine(String... headers) {
        return Stream.of(headers).noneMatch(header -> BREAK.matcher(header).find());
    }

    /** The party with exactly this address; only case and surrounding blanks are forgiven. */
    public static Optional<Receiver> receiver(Job job, String to) {
        return job.parties().stream().filter(party -> party.address().equalsIgnoreCase(to.trim())).findFirst()
                .map(party -> new Receiver(party.address(), party));
    }
}
