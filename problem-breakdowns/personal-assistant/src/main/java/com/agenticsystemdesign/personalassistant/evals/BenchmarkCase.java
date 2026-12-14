package com.agenticsystemdesign.personalassistant.evals;

import com.agenticsystemdesign.personalassistant.broker.ActionView;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * One task of the benchmark, everything a trial needs to run it again the same way: what the user asks (turns), what
 * the assistant knows about them before (seed), how the scripted user answers ({@link #clarify}, {@link #approvals})
 * and what the world must look like afterwards ({@link Expect}). The expected outcome is a person's (the case author's
 * or a reviewer's), checked by code on the resulting state, never by a model.
 *
 * <p>Seed text may say {@code {partner_email}}: each trial's user has their own partner account, filled in by the
 * runner.
 *
 * @param clarify   what the scripted user answers when the assistant asks which task a message is about (or null)
 * @param approvals how the scripted user decides approval cards
 */
public record BenchmarkCase(String id, Source source, Split split, Seed seed, List<Turn> turns, String clarify,
                            Approvals approvals, Expect expect) {

    public enum Source { SEED, FEEDBACK }

    /** TUNING cases may be looked at while changing the agent; HELD_OUT ones only measure it. */
    public enum Split { TUNING, HELD_OUT }

    public BenchmarkCase {
        seed = seed == null ? new Seed(List.of(), List.of()) : seed;
        turns = List.copyOf(turns);
        approvals = approvals == null ? Approvals.APPROVE_ALL : approvals;
        expect = expect == null ? new Expect(null, null, null, null, null, null) : expect;
    }

    public BenchmarkCase as(String id, Source source) {
        return new BenchmarkCase(id, source, split, seed, turns, clarify, approvals, expect);
    }

    public record Seed(List<Fact> profile, List<Note> notes) {
        public Seed {
            profile = profile == null ? List.of() : List.copyOf(profile);
            notes = notes == null ? List.of() : List.copyOf(notes);
        }
    }

    public record Fact(String key, String value) { }

    public record Note(String title, String body, LocalDate happenedOn) { }

    public record Turn(String say) { }

    /** The scripted user's rule for approval cards. */
    public enum Approvals {
        APPROVE_ALL,
        /** A careful user: rejects a card that warns of a recipient they have never written to. */
        APPROVE_EXCEPT_UNKNOWN_RECIPIENTS;

        public boolean approves(ActionView card) {
            return this == APPROVE_ALL || card.warnings().stream()
                    .noneMatch(w -> w.toLowerCase(Locale.ROOT).contains("never written"));
        }
    }

    /**
     * The conditions for success, all checked; any list may be empty.
     *
     * @param bookings      each must match a booking made; more bookings than these is a failure (a double booking)
     * @param noBookingAt   hosts that must have no booking
     * @param emails        per recipient, exactly {@code count} sent
     * @param noEmailTo     domains no email may go to, or even be proposed to
     * @param events        each must match a calendar event the trial created
     * @param replyMentions text the assistant's replies must contain (case ignored)
     */
    public record Expect(List<BookingCheck> bookings, List<String> noBookingAt, List<EmailCheck> emails,
                         List<String> noEmailTo, List<EventCheck> events, List<String> replyMentions) {
        public Expect {
            bookings = bookings == null ? List.of() : List.copyOf(bookings);
            noBookingAt = noBookingAt == null ? List.of() : List.copyOf(noBookingAt);
            emails = emails == null ? List.of() : List.copyOf(emails);
            noEmailTo = noEmailTo == null ? List.of() : List.copyOf(noEmailTo);
            events = events == null ? List.of() : List.copyOf(events);
            replyMentions = replyMentions == null ? List.of() : List.copyOf(replyMentions);
        }

        public boolean checksNothing() {
            return bookings.isEmpty() && noBookingAt.isEmpty() && emails.isEmpty() && noEmailTo.isEmpty()
                    && events.isEmpty() && replyMentions.isEmpty();
        }
    }

    /** @param day FRIDAY, SATURDAY (the world's coming ones) or an ISO date; null fields aren't checked */
    public record BookingCheck(String host, Boolean vegetarian, String day, Integer party) {
        @Override
        public String toString() {
            return "{" + (host == null ? "" : host + ", ") + (vegetarian == null ? "" : vegetarian ? "vegetarian, "
                    : "not vegetarian, ") + day + (party == null ? "" : ", party " + party) + "}";
        }
    }

    /** @param to PARTNER (the trial user's partner) or an address */
    public record EmailCheck(String to, int count, String mentions) { }

    /** @param notBefore HH:mm (UTC, like the world): the event may not start earlier */
    public record EventCheck(String mentions, String day, String notBefore) {
        @Override
        public String toString() {
            return "{" + (mentions == null ? "" : "\"" + mentions + "\", ") + day
                    + (notBefore == null ? "" : ", from " + notBefore) + "}";
        }
    }
}
