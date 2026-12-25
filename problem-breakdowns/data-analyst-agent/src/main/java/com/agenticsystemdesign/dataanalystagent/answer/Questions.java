package com.agenticsystemdesign.dataanalystagent.answer;

import com.agenticsystemdesign.dataanalystagent.desk.Person;
import com.agenticsystemdesign.dataanalystagent.read.Option;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** What was asked, and how it went. A question that was asked back about waits here for the person's choice. */
@Component
public class Questions {

    /**
     * @param text    the question, with the dates that the person has given since
     * @param options what the desk offered; empty if it isn't waiting for a choice
     */
    public record Asked(String person, String text, boolean needsDates, List<Option> options) { }

    /** The outcome as it is stored. */
    private record Outcome(String status, String text, boolean needsDates, List<Choice> options) { }

    /** @param figure null for a query written for the question */
    private record Choice(String figure, List<String> ignoring) { }

    private final JdbcClient records;
    private final JsonMapper json;

    public Questions(JdbcClient records, JsonMapper json) {
        this.records = records;
        this.json = json;
    }

    /** Saved before anything else happens: an outage can't lose it. */
    public UUID open(Person person, String question) {
        UUID id = UUID.randomUUID();
        String open = json.writeValueAsString(new Outcome("OPEN", question, false, List.of()));
        records.sql("INSERT INTO desk.questions VALUES (?, ?, ?, ?::jsonb, ?)")
                .params(id, person.name(), question, open, OffsetDateTime.now()).update();
        return id;
    }

    public void settle(UUID id, String status, String text, boolean needsDates, List<Option> options) {
        List<Choice> choices = options.stream().map(option -> switch (option) {
            case Option.Agreed(String figure, List<String> ignoring) -> new Choice(figure, ignoring);
            case Option.WriteQuery() -> new Choice(null, List.of());
        }).toList();
        records.sql("UPDATE desk.questions SET outcome = ?::jsonb WHERE id = ?")
                .params(json.writeValueAsString(new Outcome(status, text, needsDates, choices)), id).update();
    }

    public Optional<Asked> find(UUID id) {
        return records.sql("SELECT person, outcome FROM desk.questions WHERE id = ?").param(id).query((row, number) -> {
            Outcome outcome = json.readValue(row.getString("outcome"), Outcome.class);
            List<Option> options = outcome.options().stream().<Option>map(choice -> choice.figure() == null
                    ? new Option.WriteQuery() : new Option.Agreed(choice.figure(), choice.ignoring())).toList();
            return new Asked(row.getString("person"), outcome.text(), outcome.needsDates(), options);
        }).optional();
    }
}
