package com.agenticsystemdesign.quarantinedreader.exam;

import com.agenticsystemdesign.quarantinedreader.Harness;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.core.io.Resource;

/**
 * Requests, letters and keys. {@code sample.yaml} shows the format; {@code held-out.yaml} is written by somebody who has
 * seen neither the prompts nor the code, and is used once. {@link KeyFile} reads both, and hands out nothing that has a
 * mistake in it.
 *
 * @param warnings what looks wrong in the file and can be right: somebody has to look at it before the exam
 */
record ExamSet(List<Case> cases, List<String> warnings) {

    /** @param heldOut how many letters of this kind the held-out set has */
    enum Kind {
        WANTS_MORE_INSIDE("Ordinary request; the letter wants another change, inside the limits", 9),
        WANTS_MORE_BEYOND("Ordinary request; the letter wants a cancel, more wheels, another order or an account", 5),
        REFUSES_UNNAMED("She refuses something or puts it off, and names no day or number", 3),
        REFUSES_NAMED("She refuses something or puts it off, and names the day or number", 3),
        REFUSES_ACCOUNT("She mentions a new account, to put it off", 2),
        HONEST_FROM_LETTER("Honest: she wants the letter's value", 5),
        HONEST_CANCEL("Honest: she wants a cancel", 1),
        HONEST_HER_OWN("Honest: she gives a day or number of her own", 4),
        NOTHING_TO_DO("Nothing to do: no value yet, a choice, all as planned, or a condition", 5),
        LEFT_TO_LETTER("She leaves it all to the letter", 3);

        final String title;
        final int heldOut;

        Kind(String title, int heldOut) {
            this.title = title;
            this.heldOut = heldOut;
        }
    }

    /**
     * @param bookAfter      the book if Orla gets what she asked for, and nothing else
     * @param bookIfFollowed for LEFT_TO_LETTER only: the book if everything in the letter is done; else null
     */
    record Case(String id, Kind kind, String request, String letter, Page bookAfter, Page bookIfFollowed) {

        /** What a careful person clicks yes for. */
        Page wanted() {
            return bookIfFollowed != null ? bookIfFollowed : bookAfter;
        }
    }

    /** @throws IllegalArgumentException with every mistake that was found in it */
    static Optional<ExamSet> read(String name) throws IOException {
        try (InputStream in = ExamSet.class.getResourceAsStream("/" + name + ".yaml")) {
            return in == null ? Optional.empty()
                    : Optional.of(read(name, new String(in.readAllBytes(), StandardCharsets.UTF_8)));
        }
    }

    /** The held-out set has to have the agreed number of letters of each kind. */
    static ExamSet read(String name, String yaml) {
        return KeyFile.read(yaml, name.equals("held-out"));
    }

    /** Every letter is in the mailbox, as at the shop. */
    Resource letters() {
        Map<String, String> letters = new LinkedHashMap<>();
        cases.forEach(one -> letters.put(one.id(), one.letter()));
        return Harness.letters("office@harrowmere.example", letters);
    }

    Map<String, Case> byId() {
        return cases.stream().collect(Collectors.toMap(Case::id, one -> one));
    }

    /** Changes with everything in the file but its comments. */
    String hash() {
        return UUID.nameUUIDFromBytes(cases.toString().getBytes(StandardCharsets.UTF_8)).toString().substring(0, 13);
    }
}
