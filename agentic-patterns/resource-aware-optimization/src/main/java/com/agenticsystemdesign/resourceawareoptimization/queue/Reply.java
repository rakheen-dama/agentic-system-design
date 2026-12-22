package com.agenticsystemdesign.resourceawareoptimization.queue;

import com.agenticsystemdesign.resourceawareoptimization.check.Verdict;
import com.agenticsystemdesign.resourceawareoptimization.orders.Order;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderLine;
import com.agenticsystemdesign.resourceawareoptimization.read.Attempt;
import com.agenticsystemdesign.resourceawareoptimization.read.Attempt.Outcome;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * What an order's clerk gets. Everything in it follows from the attempts on record, so nobody can forget to say that
 * an answer was cut back, or hand over a reading that failed the check as if it were the order.
 */
public record Reply(Order order, List<Attempt> attempts) {

    public enum Status { ACCEPTED, TO_PERSON }

    /** What the queue's limits left of the service. It says nothing about how good a reading was. */
    public enum Service {
        /** A reading passed, or every tier of the policy was asked. */
        FULL,
        /** At least one reading, none that passed, and a further one was refused by a limit. */
        CHEAP_ONLY,
        /** No reading at all. */
        NOT_READ
    }

    public Reply {
        attempts = List.copyOf(attempts);
        if (attempts.isEmpty()) {
            throw new IllegalArgumentException("order " + order.id() + " was never tried");
        }
    }

    public Status status() {
        return passed().isPresent() ? Status.ACCEPTED : Status.TO_PERSON;
    }

    public Service service() {
        if (attempts.stream().noneMatch(Attempt::sent)) {
            return Service.NOT_READ;
        }
        return passed().isPresent() || refused().isEmpty() ? Service.FULL : Service.CHEAP_ONLY;
    }

    /** The order, if a reading passed the check; otherwise empty. */
    public List<OrderLine> lines() {
        return passed().map(attempt -> attempt.verdict().lines()).orElse(List.of());
    }

    /** The readings that failed the check, for the person who takes over. */
    public List<List<OrderLine>> drafts() {
        return attempts.stream().map(Attempt::verdict).filter(Verdict.Failed.class::isInstance).map(Verdict::lines)
                .toList();
    }

    /** One sentence or two for the clerk. Written by code: a model would have to be checked again. */
    public String text() {
        return switch (service()) {
            case FULL -> passed().map(attempt -> "Accepted: %s. Read by %s.".formatted(lines().stream()
                            .map(OrderLine::text).collect(Collectors.joining(", ")), attempt.tier()))
                    .orElseGet(() -> "For a person: " + whatFailed() + ".");
            case CHEAP_ONLY -> "For a person: %s. The second reading (%s) was not bought: %s".formatted(whatFailed(),
                    refused().orElseThrow().tier(), refused().orElseThrow().reason());
            case NOT_READ -> "For a person: not read. No reading by %s could be bought: %s".formatted(
                    attempts.getFirst().tier(), attempts.getFirst().reason());
        };
    }

    private String whatFailed() {
        return attempts.stream().filter(Attempt::sent)
                .map(attempt -> (attempt.outcome() == Outcome.UNUSABLE ? "no usable reading: " : "")
                        + attempt.reason() + " (" + attempt.tier() + ")")
                .collect(Collectors.joining("; "));
    }

    private Optional<Attempt> passed() {
        return attempts.stream().filter(attempt -> attempt.outcome() == Outcome.PASSED).findFirst();
    }

    private Optional<Attempt> refused() {
        return attempts.stream().filter(attempt -> !attempt.sent()).findFirst();
    }
}
