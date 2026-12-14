package com.agenticsystemdesign.incidentinvestigationagent.feedback;

import com.agenticsystemdesign.incidentinvestigationagent.catalog.Catalog;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.CauseKind;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Responders' answers: a rating (of the report or one update) and the confirmed cause (one per investigation, the
 * primary key). Each is a row, and its event ({@link ReportRated}, {@link CauseConfirmed}) is published inside the
 * same transaction, so listeners bound to the commit see only what was saved. Silence writes nothing: it is not
 * success. Responders are named, not authenticated (the app listens on loopback only).
 */
@RestController
class FeedbackController {

    record RatingRequest(String rating, String comment, String responder,
                         @JsonProperty("update_seq") Integer updateSeq) { }

    record ConfirmationRequest(@JsonProperty("cause_kind") String causeKind, String service,
                               @JsonProperty("change_id") String changeId, String statement,
                               @JsonProperty("confirmed_by") String confirmedBy) { }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    private final Catalog catalog;

    FeedbackController(JdbcClient jdbc, TransactionTemplate tx, ApplicationEventPublisher events, Catalog catalog) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.events = events;
        this.catalog = catalog;
    }

    @PostMapping("/investigations/{id}/feedback")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Long> rate(@PathVariable String id, @RequestBody RatingRequest r) {
        Rating rating = oneOf(Rating.class, "rating", r.rating());
        required("responder", r.responder());
        requireInvestigation(id);
        if (r.updateSeq() != null && jdbc.sql("select 1 from updates where investigation_id = :i and seq = :s")
                .param("i", id).param("s", r.updateSeq()).query(Integer.class).optional().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no update " + r.updateSeq() + " in " + id);
        }
        long feedbackId = tx.execute(status -> {
            long fid = jdbc.sql("""
                            insert into feedback (investigation_id, update_seq, rating, comment, responder)
                            values (:i, :s, :r, :c, :who) returning id""")
                    .param("i", id).param("s", r.updateSeq()).param("r", rating.name()).param("c", r.comment())
                    .param("who", r.responder().strip()).query(Long.class).single();
            events.publishEvent(new ReportRated(id, fid));
            return fid;
        });
        return Map.of("feedback_id", feedbackId);
    }

    @PostMapping("/investigations/{id}/confirmation")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, String> confirm(@PathVariable String id, @RequestBody ConfirmationRequest c) {
        CauseKind kind = oneOf(CauseKind.class, "cause_kind", c.causeKind());
        if (c.service() == null || catalog.service(c.service()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "service must be one of " + catalog.allIds());
        }
        required("statement", c.statement());
        required("confirmed_by", c.confirmedBy());
        requireInvestigation(id);
        if (!has("select 1 from reports where investigation_id = :i", id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, id + " hasn't reported yet");
        }
        tx.executeWithoutResult(status -> {
            int saved = jdbc.sql("""
                            insert into confirmations (investigation_id, cause_kind, service, change_id, statement,
                                                       confirmed_by)
                            values (:i, :k, :s, :ch, :st, :by) on conflict (investigation_id) do nothing""")
                    .param("i", id).param("k", kind.name()).param("s", c.service())
                    .param("ch", c.changeId() == null || c.changeId().isBlank() ? null : c.changeId().strip())
                    .param("st", c.statement().strip()).param("by", c.confirmedBy().strip()).update();
            if (saved == 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, id + "'s cause was already confirmed");
            }
            events.publishEvent(new CauseConfirmed(id));
        });
        return Map.of("investigation_id", id);
    }

    private void requireInvestigation(String id) {
        if (!has("select 1 from investigations where id = :i", id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no investigation " + id);
        }
    }

    private boolean has(String sql, String id) {
        return jdbc.sql(sql).param("i", id).query(Integer.class).optional().isPresent();
    }

    private static <E extends Enum<E>> E oneOf(Class<E> type, String field, String value) {
        try {
            return Enum.valueOf(type, required(field, value).strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " must be one of "
                    + Arrays.toString(type.getEnumConstants()));
        }
    }

    private static String required(String field, String value) {
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " is required");
        }
        return value;
    }
}
