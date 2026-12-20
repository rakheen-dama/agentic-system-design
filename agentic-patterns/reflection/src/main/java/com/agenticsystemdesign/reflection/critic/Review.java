package com.agenticsystemdesign.reflection.critic;

import java.util.ArrayList;
import java.util.List;

/**
 * What one review came to.
 *
 * @param readable whether the critic answered at all; without an answer the version counts as not reviewed
 * @param answers  what it said about each criterion, OK included, before any of it was checked
 * @param findings the accusations that {@link FindingFilter} let through
 * @param unproven the ones it didn't: never acted on, and never an approval either
 * @param failure  why the critic's call for a repair didn't go through, or null: the review counts, and the run ends
 */
public record Review(boolean readable, List<Answer> answers, List<Finding> findings, List<Unproven> unproven,
                     RuntimeException failure) {

    /** No review: the version failed the code checks, or the critic's call failed. */
    public static final Review NONE = new Review(false, List.of(), List.of(), List.of());

    public Review(boolean readable, List<Answer> answers, List<Finding> findings, List<Unproven> unproven) {
        this(readable, answers, findings, unproven, null);
    }

    public record Answer(boolean violated, Finding claim) { }

    public record Unproven(Criterion criterion, String factId, String reason) { }

    static Review of(ReviewPacket packet, List<Answer> answers) {
        List<Finding> findings = new ArrayList<>();
        List<Unproven> unproven = new ArrayList<>();
        for (Answer answer : answers) {
            if (answer.violated()) {
                Finding claim = answer.claim();
                FindingFilter.refusal(packet, claim).ifPresentOrElse(
                        reason -> unproven.add(new Unproven(claim.criterion(), claim.factId(), reason)),
                        () -> findings.add(claim));
            }
        }
        return new Review(true, answers, findings, unproven);
    }

    Review cutShortBy(RuntimeException failure) {
        return new Review(readable, answers, findings, unproven, failure);
    }

    boolean needsRepair() {
        return !readable || !unproven.isEmpty();
    }

    /**
     * This review together with the critic's second reply. What either of them proved counts. An accusation without
     * proof goes away only when the second reply proves one for the same criterion, or when the first had proved the same
     * one already. "OK" doesn't do it: taking an accusation back isn't an approval.
     */
    Review repairedBy(Review second) {
        if (!readable) {
            return second;
        }
        List<Finding> proven = new ArrayList<>(findings);
        second.findings.stream().filter(f -> proven.stream().noneMatch(p -> p.sameAs(f))).forEach(proven::add);
        List<Unproven> still = new ArrayList<>(unproven);
        second.unproven.stream().filter(u -> unproven.stream().noneMatch(a -> a.criterion() == u.criterion()))
                .forEach(still::add);
        still.removeIf(u -> second.findings.stream().anyMatch(f -> f.criterion() == u.criterion())
                || findings.stream().anyMatch(f -> f.criterion() == u.criterion() && f.factId().equals(u.factId())));
        return new Review(true, answers, proven, still);
    }
}
