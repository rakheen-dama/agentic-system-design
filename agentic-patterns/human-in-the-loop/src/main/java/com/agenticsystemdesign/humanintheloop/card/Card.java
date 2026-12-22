package com.agenticsystemdesign.humanintheloop.card;

import com.agenticsystemdesign.humanintheloop.card.Decision.Kind;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * The question to a person, open for one version of one proposal. The workflow owns it, and everything that happens to
 * it happens in one of the workflow's steps: {@link #refuse} and {@link #decide} are one step, {@link #close} is another.
 * So the first decision counts, and what a person was told is what happens.
 */
public final class Card {

    /** A proposal that still isn't settled after this many versions isn't changed any more. */
    public static final int LAST_VERSION = 5;

    public enum Refused { CLOSED, OUTDATED, LAST, ROLE }

    /** Why a decision doesn't count, with the sentence for whoever sent it. */
    public record Refusal(Refused kind, String message) { }

    private final Proposal proposal;
    private final long expiresAt;
    private Decision decision;
    private boolean closed;

    public Card(Proposal proposal, long expiresAtMillis) {
        this.proposal = proposal;
        this.expiresAt = expiresAtMillis;
    }

    /** Whether this decision can't count; null when it can.  */
    public Refusal refuse(Decision d, long nowMillis) {
        if (!d.proposalId().equals(proposal.id())) {
            return new Refusal(Refused.CLOSED, "this card isn't open");
        }
        if (closed || decided() || nowMillis >= expiresAt) { // the timer may not have closed it yet: the clock has
            return new Refusal(Refused.CLOSED, closedBecause(decided() ? decision.by().name() : Person.NOBODY.name(),
                    expiresAt));
        }
        if (d.version() != proposal.version()) {
            return new Refusal(Refused.OUTDATED, "the card is at version " + proposal.version() + " now");
        }
        if (d.kind() == Kind.EDIT && proposal.version() == LAST_VERSION) {
            return new Refusal(Refused.LAST, "changed too often: approve or reject");
        }
        if (d.kind() == Kind.APPROVE && !d.by().covers(proposal.verdict().role())) {
            return new Refusal(Refused.ROLE, "needs a " + proposal.verdict().role());
        }
        return null;
    }

    /** Only for a decision that {@link #refuse} had nothing against. */
    public void decide(Decision d) {
        decision = d;
    }

    public boolean decided() {
        return decision != null;
    }

    /** Ends the question, and says how it was answered. Silence is a no. */
    public Decision close() {
        closed = true;
        return decided() ? decision
                : new Decision(proposal.id(), proposal.version(), Kind.EXPIRE, Person.NOBODY, null, null);
    }

    public long expiresAt() {
        return expiresAt;
    }

    public Duration timeLeft(long nowMillis) {
        return Duration.ofMillis(Math.max(0, expiresAt - nowMillis));
    }

    /** The sentence for a late decision. The database can say it too, once the workflow is gone. */
    public static String closedBecause(String decidedBy, long expiresAtMillis) {
        return decidedBy.equals(Person.NOBODY.name())
                ? "expired: nobody decided by " + clock(expiresAtMillis) + ", so the answer was no"
                : "already decided by " + decidedBy;
    }

    static String clock(long millis) {
        return DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
                .format(Instant.ofEpochMilli(millis));
    }
}
