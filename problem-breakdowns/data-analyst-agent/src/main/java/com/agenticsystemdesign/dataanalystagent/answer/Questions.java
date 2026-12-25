package com.agenticsystemdesign.dataanalystagent.answer;

import com.agenticsystemdesign.dataanalystagent.desk.Person;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What was asked, by whom, and how it went. */
@Component
public class Questions {

    public record Asked(String person, String text) { }

    private final JdbcClient records;

    public Questions(JdbcClient records) {
        this.records = records;
    }

    /** Saved before anything else happens: an outage of the model can't lose it. */
    public UUID open(Person person, String question) {
        UUID id = UUID.randomUUID();
        records.sql("INSERT INTO desk.questions (id, person, question, status, asked_at) VALUES (?, ?, ?, 'OPEN', ?)")
                .params(id, person.name(), question, OffsetDateTime.now()).update();
        return id;
    }

    public void settle(UUID id, String status) {
        records.sql("UPDATE desk.questions SET status = ? WHERE id = ?").params(status, id).update();
    }

    public Optional<Asked> find(UUID id) {
        return records.sql("SELECT person, question FROM desk.questions WHERE id = ?").param(id)
                .query((row, number) -> new Asked(row.getString("person"), row.getString("question"))).optional();
    }
}
