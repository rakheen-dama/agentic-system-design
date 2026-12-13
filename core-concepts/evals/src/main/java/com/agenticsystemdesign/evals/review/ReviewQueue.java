package com.agenticsystemdesign.evals.review;

import com.agenticsystemdesign.evals.Conflict;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Production conversations waiting for a person. Guarantees: a sample takes every conversation with a signal
 * (a thumbs-down, a failed online check, a shadow that would have acted differently) plus a seeded random share of
 * the rest ({@link Sampler}), so failures nobody reported are looked at too, and the same seed picks the same
 * conversations; a conversation is queued at most once (a unique key), keeping the reason it was first picked for;
 * a review always names its reviewer (the database checks it too).
 */
@Component
public class ReviewQueue {

    public enum Verdict { CONFIRMED_FAILURE, OK }

    /** One queued conversation, with what a reviewer needs to judge it. */
    public record Item(long id, String conversationId, String reason, String status, String reviewer, String note,
                       String caseId, String customerId, String versionId, String message, String reply) { }

    /** @param added how many of the picks were new to the queue */
    public record Sample(long seed, int percent, int picked, int added, List<Item> items) { }

    private final JdbcClient jdbc;

    public ReviewQueue(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Queues this sample of the experiment's DONE conversations (every DONE one when {@code experimentId} is null).
     *
     * @param percent share (0..100) of the conversations without a signal to pick at random
     */
    public Sample sample(String experimentId, long seed, int percent) {
        if (percent < 0 || percent > 100) {
            throw new IllegalArgumentException("percent must be 0..100, not " + percent);
        }
        record Signals(Sampler.Conversation conversation, String failedChecks) { }
        String where = "where c.status = 'DONE'" + (experimentId == null ? "" : " and c.experiment_id = ?");
        var query = jdbc.sql("""
                select c.conversation_id,
                       exists (select 1 from feedback f
                               where f.conversation_id = c.conversation_id and f.rating = 'DOWN') as reported,
                       (select string_agg(o.check_name, ',' order by o.check_name) from online_checks o
                        where o.conversation_id = c.conversation_id and o.verdict = 'FAIL') as failed_checks,
                       exists (select 1 from shadow_runs s
                               where s.conversation_id = c.conversation_id and s.diverged) as shadow_diverged
                from conversations c %s order by c.created_at, c.conversation_id""".formatted(where));
        if (experimentId != null) {
            query = query.param(experimentId);
        }
        List<Signals> signals = query.query((rs, n) -> new Signals(new Sampler.Conversation(
                rs.getString("conversation_id"), rs.getBoolean("reported"), rs.getString("failed_checks") != null,
                rs.getBoolean("shadow_diverged")), rs.getString("failed_checks"))).list();

        List<Sampler.Pick> picks = Sampler.select(signals.stream().map(Signals::conversation).toList(), seed, percent);
        int added = 0;
        List<Item> items = new ArrayList<>();
        for (Sampler.Pick pick : picks) {
            String failed = signals.stream()
                    .filter(s -> s.conversation().conversationId().equals(pick.conversationId()))
                    .findFirst().map(Signals::failedChecks).orElse(null);
            added += jdbc.sql("""
                            insert into review_items (conversation_id, reason) values (?, ?)
                            on conflict (conversation_id) do nothing""")
                    .params(pick.conversationId(), reason(pick.reasons(), failed)).update();
            items.add(item(pick.conversationId()));
        }
        return new Sample(seed, percent, picks.size(), added, items);
    }

    /** {@code REPORTED}, {@code FLAGGED:<check>[,<check>]}, {@code SHADOW_DIVERGED}, {@code RANDOM}, joined by "; ". */
    static String reason(List<Sampler.Reason> reasons, String failedChecks) {
        return reasons.stream().map(r -> switch (r) {
            case REPORTED -> "REPORTED";
            case FLAGGED -> "FLAGGED:" + failedChecks;
            case SHADOW_DIVERGED -> "SHADOW_DIVERGED";
            case SAMPLED -> "RANDOM";
        }).collect(Collectors.joining("; "));
    }

    /** @param status OPEN, CONFIRMED_FAILURE or OK; null for all */
    public List<Item> items(String status) {
        String where = status == null ? "" : "where r.status = ?";
        var query = jdbc.sql(SELECT + where + " order by r.id");
        if (status != null) {
            query = query.param(status);
        }
        return query.query((rs, n) -> item(rs)).list();
    }

    /** Marks an open item OK: a person looked and found nothing wrong. */
    public Item reviewOk(long id, String reviewer, String note) {
        Promotion.requireReviewer(reviewer);
        int n = jdbc.sql("""
                        update review_items set status = 'OK', reviewer = ?, note = ?, reviewed_at = now()
                        where id = ? and status = 'OPEN'""")
                .params(reviewer, note, id).update();
        if (n == 0) {
            requireOpen(jdbc, id);
        }
        return item(id);
    }

    Item item(long id) {
        return jdbc.sql(SELECT + "where r.id = ?").param(id).query((rs, n) -> item(rs)).optional()
                .orElseThrow(() -> new NoSuchElementException("no review item " + id));
    }

    private Item item(String conversationId) {
        return jdbc.sql(SELECT + "where r.conversation_id = ?").param(conversationId).query((rs, n) -> item(rs))
                .single();
    }

    /** @throws NoSuchElementException if there is no such item; {@link Conflict} if it isn't OPEN */
    static void requireOpen(JdbcClient jdbc, long id) {
        String status = jdbc.sql("select status from review_items where id = ?").param(id).query(String.class)
                .optional().orElseThrow(() -> new NoSuchElementException("no review item " + id));
        if (!"OPEN".equals(status)) {
            throw new Conflict("review item " + id + " was already reviewed: " + status);
        }
    }

    private static final String SELECT = """
            select r.id, r.conversation_id, r.reason, r.status, r.reviewer, r.note, r.case_id,
                   c.customer_id, c.version_id, c.message, c.reply
            from review_items r join conversations c using (conversation_id)
            """;

    private static Item item(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Item(rs.getLong("id"), rs.getString("conversation_id"), rs.getString("reason"),
                rs.getString("status"), rs.getString("reviewer"), rs.getString("note"), rs.getString("case_id"),
                rs.getString("customer_id"), rs.getString("version_id"), rs.getString("message"),
                rs.getString("reply"));
    }
}
