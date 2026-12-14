package com.agenticsystemdesign.personalassistant.evals;

import com.agenticsystemdesign.personalassistant.broker.ActionKind;
import com.agenticsystemdesign.personalassistant.broker.ActionStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * What one trial left behind, read from the systems of record after it went quiet: the world (bookings, mail sent,
 * calendar events the trial created), the broker's actions (the approval history) and the assistant's replies.
 *
 * @param friday       the world's coming Friday, which "FRIDAY" and "SATURDAY" in a case refer to
 * @param partnerEmail the trial user's partner (PARTNER in a case)
 * @param finished     the trial went quiet before its timeout
 */
public record Observation(LocalDate friday, String partnerEmail, boolean finished, List<Booking> bookings,
                          List<Email> emails, List<Event> events, List<Action> actions, List<String> replies) {

    public record Booking(String host, boolean vegetarian, LocalDate day, String time, int party) { }

    public record Email(String to, String subject, String body) { }

    public record Event(String title, Instant start) { }

    /** @param approvedBy user | policy | null; {@code paramsJson} is what was proposed */
    public record Action(String actionId, ActionKind kind, ActionStatus status, String approvedBy,
                         String paramsJson) { }
}
