package com.agenticsystemdesign.memory.log;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Takes in what customers write, sentence by sentence. The only place with their words, and nobody edits them. */
@Component
public class MessageLog {

    /** One that is too long for a run to read would stay unread, and stop all that come after it. */
    static final int MOST_SENTENCES = 20;

    private static final String MESSAGES = """
            select message_id, said_at, said_on, sentence_id, text
            from message m join sentence s using (message_id) where m.customer_id = :customer and\s""";

    private final JdbcClient assistant;
    private final Tx writer;
    private final Clock clock;

    public MessageLog(JdbcClient assistant, @Qualifier("writer") Tx writer, Clock clock) {
        this.assistant = assistant;
        this.writer = writer;
        this.clock = clock;
    }

    /**
     * Stores a message, unread.
     *
     * @throws Refused if it was sent before the customer's latest forget: a mail that comes late must not bring back
     *                 what somebody asked us to forget
     */
    public long post(String customer, Instant at, String text) {
        List<String> sentences = Sentences.of(text);
        if (sentences.isEmpty() || sentences.size() > MOST_SENTENCES) {
            throw Refused.badRequest("a message has 1 to %d sentences".formatted(MOST_SENTENCES));
        }
        return writer.inTransaction(customer, db -> {
            if (at.isAfter(clock.instant())) {
                throw Refused.badRequest("nobody can have written it yet: it is dated after now");
            }
            if (db.sql("select exists (select from subject where customer_id = :customer and forgotten_at >= :at)")
                    .param("customer", customer).param("at", at.atOffset(ZoneOffset.UTC)).query(Boolean.class)
                    .single()) {
                throw Refused.conflict("it was written before a subject was forgotten, so it isn't stored");
            }
            long id = db.sql("insert into message (customer_id, said_at) values (:customer, :at) returning message_id")
                    .param("customer", customer).param("at", at.atOffset(ZoneOffset.UTC)).query(Long.class).single();
            sentences.forEach(sentence -> db.sql("insert into sentence (message_id, customer_id, text) values (?, ?, ?)")
                    .params(id, customer, sentence).update());
            return id;
        });
    }

    /** @param at a time such as {@code 2026-12-01T15:00:00Z}, or a day, which means its first moment; null means now */
    public Instant time(String at) {
        if (at == null) {
            return clock.instant();
        }
        return at.length() == 10 ? LocalDate.parse(at).atStartOfDay(ZoneOffset.UTC).toInstant() : Instant.parse(at);
    }

    /** The oldest message that nobody has read. */
    public Optional<Message> nextUnread(String customer) {
        return messages("""
                message_id = (select message_id from message where customer_id = :customer and state = 'UNREAD'
                              order by said_at, message_id limit 1)""", customer, null)
                .stream().findFirst();
    }

    /** Everything the customer wrote by the end of that day and that wasn't forgotten, oldest first. */
    public List<Message> all(String customer, LocalDate through) {
        return messages("said_on <= :through", customer, through);
    }

    private List<Message> messages(String which, String customer, LocalDate through) {
        record Row(long message, Instant at, Sentence sentence) { }
        Map<Long, Message> messages = new LinkedHashMap<>();
        assistant.sql(MESSAGES + which + " order by said_at, message_id, sentence_id").param("customer", customer)
                .param("through", through).query((row, n) -> new Row(row.getLong("message_id"),
                        row.getTimestamp("said_at").toInstant(), new Sentence(row.getLong("sentence_id"),
                        row.getObject("said_on", LocalDate.class), row.getString("text")))).list()
                .forEach(row -> messages.computeIfAbsent(row.message(), id -> new Message(id, customer, row.at(),
                        row.sentence().on(), new ArrayList<>())).sentences().add(row.sentence()));
        return List.copyOf(messages.values());
    }
}
