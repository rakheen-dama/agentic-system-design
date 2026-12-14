package com.agenticsystemdesign.personalassistant.broker;

import static com.agenticsystemdesign.personalassistant.broker.ActionStatus.APPROVED;
import static com.agenticsystemdesign.personalassistant.broker.ActionStatus.DONE;
import static com.agenticsystemdesign.personalassistant.broker.ActionStatus.FAILED;
import static com.agenticsystemdesign.personalassistant.broker.ActionStatus.UNKNOWN;
import static com.agenticsystemdesign.personalassistant.broker.RecoveryPlan.Found.ABSENT;
import static com.agenticsystemdesign.personalassistant.broker.RecoveryPlan.Found.FOUND;
import static com.agenticsystemdesign.personalassistant.broker.RecoveryPlan.Found.UNAVAILABLE;

import com.agenticsystemdesign.personalassistant.broker.ActionStore.Row;
import com.agenticsystemdesign.personalassistant.world.World;
import com.agenticsystemdesign.personalassistant.world.World.NewEvent;
import com.agenticsystemdesign.personalassistant.world.World.OutgoingMail;
import com.agenticsystemdesign.personalassistant.world.WorldException;
import io.temporal.failure.ApplicationFailure;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Component 9: the executor ({@link BrokerActivities}, on the trusted queue {@code broker}). Guarantee: <b>an approved
 * action is done at most once, exactly as approved, and never reported done unless it was</b>.
 * <ul>
 *   <li>It starts only by moving APPROVED -> EXECUTING with the binding hash recomputed from the stored parameters;</li>
 *   <li>it sends those parameters with the user's credential from the vault and the idempotency key saved with the
 *       proposal (the calendar's key, the email's Message-ID);</li>
 *   <li>a lost response leaves the action EXECUTING and fails the attempt, so Temporal retries; the retry finds it
 *       EXECUTING and follows {@link RecoveryPlan} instead of sending blindly.</li>
 * </ul>
 */
@Component
class BrokerExecutor implements BrokerActivities {

    private static final Logger log = LoggerFactory.getLogger("harness");

    /**
     * No provider call outlives this (the world's calls are in-process; production sets each client's timeout below
     * it), and it is under the activity's 1-minute start-to-close: an attempt older than this is over.
     */
    static final Duration PROVIDER_CALL_LIMIT = Duration.ofSeconds(30);

    private record Sent(ActionStatus status, Map<String, String> result) { }

    private record Check(RecoveryPlan.Found found, String detail) { }

    private final ActionStore actions;
    private final Vault vault;
    private final World world;

    BrokerExecutor(ActionStore actions, Vault vault, World world) {
        this.actions = actions;
        this.vault = vault;
        this.world = world;
    }

    @Override
    public ActionView execute(String actionId) {
        Row row = actions.find(actionId).orElseThrow(() ->
                ApplicationFailure.newNonRetryableFailure("no action " + actionId, "NoSuchAction"));
        return switch (row.status()) {
            case APPROVED -> start(row);
            case EXECUTING -> recover(row); // an earlier attempt died or lost its response
            default -> row.view();
        };
    }

    private ActionView start(Row row) {
        if (!actions.claim(row.actionId(), BindingHash.of(row.kind(), row.params()), now())) {
            Row current = actions.find(row.actionId()).orElseThrow();
            if (current.status() == APPROVED) { // still approved, so the hash didn't match: never send it
                throw ApplicationFailure.newNonRetryableFailure(
                        "the action's parameters don't match what was approved", "BindingMismatch");
            }
            return current.view(); // voided (or started) meanwhile
        }
        Row claimed = actions.find(row.actionId()).orElseThrow(); // as claimed: its attempt number is the token
        if (claimed.firstSentAt() != null && readBack(claimed).found() == RecoveryPlan.Found.FOUND) {
            // Sent before (the user said "it didn't happen, try again" on an UNKNOWN): look first. Found, it's done.
            return settle(claimed, DONE, Map.of("recovered", "it had happened after all"),
                    "retry asked for, but read back: it happened");
        }
        return send(claimed);
    }

    private ActionView recover(Row row) {
        if (!actions.claimRecovery(row.actionId(), row.attempts(), now(), now().minus(PROVIDER_CALL_LIMIT))) {
            throw ApplicationFailure.newFailure("an earlier attempt may still be sending; try again later",
                    "AttemptInProgress"); // retryable: the next try finds it settled, or over
        }
        row = actions.find(row.actionId()).orElseThrow();
        var caps = RecoveryPlan.of(row.kind(), world.calendarKeyRetention());
        if (RecoveryPlan.keyStillHeld(caps, row.firstSentAt(), now())) {
            return send(row); // the provider still holds the key: the same key, so at most one effect
        }
        Check check = readBack(row);
        return switch (RecoveryPlan.afterReadBack(caps, check.found())) {
            case DONE -> settle(row, DONE, Map.of("recovered", check.detail()), "recovery: read back, it happened");
            case RESEND -> send(row); // a strong read-back found nothing: it didn't happen
            case UNKNOWN -> settle(row, UNKNOWN, Map.of("reason", "Sent, but the reply was lost and "
                    + check.detail() + "."), "recovery: can't tell whether it happened");
        };
    }

    private ActionView send(Row row) {
        Sent sent;
        try {
            sent = switch (row.kind()) {
                case SEND_EMAIL -> email(row);
                case CREATE_EVENT -> event(row);
                case WEB_FORM -> form(row);
            };
        } catch (WorldException e) {
            if (e.kind() == WorldException.Kind.LOST_RESPONSE || e.kind() == WorldException.Kind.UNAVAILABLE) {
                actions.endAttempt(row.actionId(), row.attempts());
                throw e; // it may have happened: the action stays EXECUTING and Temporal's retry recovers it
            }
            sent = new Sent(FAILED, Map.of("reason", e.getMessage()));
        } catch (IllegalStateException noCredential) {
            sent = new Sent(FAILED, Map.of("reason", noCredential.getMessage()));
        }
        return settle(row, sent.status(), sent.result(), "sent");
    }

    private Sent email(Row row) {
        Map<String, String> p = row.params();
        var mail = world.send(vault.secret(row.userId(), "mail"),
                new OutgoingMail(row.idempotencyKey(), p.get("to"), p.get("subject"), p.get("body")));
        return new Sent(DONE, Map.of("messageId", mail.messageId()));
    }

    private Sent event(Row row) {
        Map<String, String> p = row.params();
        var event = world.createEvent(vault.secret(row.userId(), "calendar"), new NewEvent(p.get("title"),
                Instant.parse(p.get("start")), Instant.parse(p.get("end")), ActionParams.attendees(p)),
                row.idempotencyKey());
        return new Sent(DONE, Map.of("eventId", event.eventId()));
    }

    /** The form, posted with the user's session for that site: 2xx done, 4xx refused, 5xx can't tell (retry). */
    private Sent form(Row row) {
        var page = world.fetch("POST", row.params().get(ActionParams.URL), ActionParams.fields(row.params()),
                vault.secret(row.userId(), "site:" + ActionParams.host(row.params())));
        String text = abbreviate(Jsoup.parse(page.html()).body().text());
        if (page.status() >= 500) {
            throw new WorldException(WorldException.Kind.UNAVAILABLE, "the site answered " + page.status());
        }
        return page.status() < 300 ? new Sent(DONE, Map.of("confirmation", text))
                : new Sent(FAILED, Map.of("reason", text));
    }

    private Check readBack(Row row) {
        Map<String, String> p = row.params();
        try {
            return switch (row.kind()) {
                case CREATE_EVENT -> world.findEvents(vault.secret(row.userId(), "calendar"), p.get("title"),
                                Instant.parse(p.get("start"))).stream().findFirst()
                        .map(e -> new Check(FOUND, "event " + e.eventId()))
                        .orElse(new Check(ABSENT, "the calendar has no such event"));
                case SEND_EMAIL -> world.sentWithMessageId(vault.secret(row.userId(), "mail"), row.idempotencyKey())
                        .stream().findFirst()
                        .map(m -> new Check(FOUND, "message " + m.messageId()))
                        .orElse(new Check(ABSENT, "the sent folder doesn't show it yet"));
                case WEB_FORM -> myBookings(row);
            };
        } catch (WorldException | IllegalStateException e) {
            return new Check(UNAVAILABLE, "the provider can't be asked right now");
        }
    }

    /**
     * "My bookings" with the user's session: is there a booking for the same party, day and time? Like the calendar's
     * title + start, it can't tell this booking from an identical one made earlier: a known limit of these read-backs.
     */
    private Check myBookings(Row row) {
        Map<String, String> fields = ActionParams.fields(row.params());
        if (!fields.keySet().containsAll(List.of("day", "time", "party"))) {
            return new Check(UNAVAILABLE, "this form can't be read back");
        }
        String host = ActionParams.host(row.params());
        var page = world.fetch("GET", "https://" + host + "/my-bookings", Map.of(), vault.secret(row.userId(),
                "site:" + host));
        if (page.status() != 200) {
            return new Check(UNAVAILABLE, "My bookings at " + host + " can't be read right now");
        }
        String wanted = fields.get("party").trim() + " guests on " + fields.get("day").trim() + " at "
                + fields.get("time").trim();
        return Jsoup.parse(page.html()).select("li").stream().map(Element::text).filter(t -> t.endsWith(": " + wanted))
                .findFirst().map(t -> new Check(FOUND, t))
                .orElse(new Check(ABSENT, "My bookings doesn't list it"));
    }

    private ActionView settle(Row row, ActionStatus to, Map<String, String> result, String note) {
        actions.settle(row.actionId(), to, result, note);
        log.info("action {} ({}) settled {}", row.actionId(), row.kind(), to); // ids only: no parameters, no secrets
        return actions.find(row.actionId()).orElseThrow().view();
    }

    private Instant now() {
        return world.clock().instant();
    }

    private static String abbreviate(String text) {
        return text.length() <= 300 ? text : text.substring(0, 300) + "...";
    }
}
