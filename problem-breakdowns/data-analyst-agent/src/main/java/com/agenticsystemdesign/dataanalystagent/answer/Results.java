package com.agenticsystemdesign.dataanalystagent.answer;

import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import com.agenticsystemdesign.dataanalystagent.compile.OfficialQuery;
import com.agenticsystemdesign.dataanalystagent.desk.Calendar;
import com.agenticsystemdesign.dataanalystagent.gate.Ran;
import com.agenticsystemdesign.dataanalystagent.read.Agreement;
import com.agenticsystemdesign.dataanalystagent.read.Reading;
import com.fasterxml.jackson.annotation.JsonRawValue;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Results in {@code desk.results}. An official row there needs an agreed sentence, or this question's chosen offer. */
@Component
public class Results {

    /** A result as it was saved. Its cells stay Postgres's own text: 23771.80 and not 23771.8. */
    public record Stored(UUID id, UUID question, boolean official, String figure, Integer version, String login,
                         String sql, @JsonRawValue String columns, @JsonRawValue String rows, boolean cutOff,
                         LocalDate dataThrough) { }

    private final JdbcClient records;
    private final JsonMapper json;
    private final Calendar calendar;

    public Results(JdbcClient records, JsonMapper json, Calendar calendar) {
        this.records = records;
        this.json = json;
        this.calendar = calendar;
    }

    /** Only a {@link Ran} goes in, so no rows end up under a query they didn't come from. */
    public SavedResult save(UUID question, Ran ran) {
        SavedResult result = new SavedResult(UUID.randomUUID(), question, ran.login(), ran.query(), ran.table(),
                calendar.data().to(), ran.at());
        Reading reading = ran.query() instanceof OfficialQuery official ? official.reading() : null;
        Figure figure = reading == null ? null : reading.meaning().figure();
        Agreement agreement = reading == null ? null : reading.agreement();
        records.sql("""
                INSERT INTO desk.results (id, question_id, login, sql, columns, rows, cut_off, data_through, ran_at,
                  figure, version, sentence, offer) VALUES (?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?, ?, ?)""")
                .params(result.id(), question, ran.login().name(), ran.query().sql(),
                        json.writeValueAsString(ran.table().columns()), json.writeValueAsString(ran.table().rows()),
                        ran.table().cutOff(), result.dataThrough(), ran.at().atOffset(ZoneOffset.UTC),
                        figure == null ? null : figure.name(), figure == null ? null : figure.version(),
                        agreement instanceof Agreement.Owner owner ? owner.sentence() : null,
                        agreement instanceof Agreement.Asker asker ? asker.offer() : null).update();
        return result;
    }

    public Optional<Stored> find(UUID id) {
        return records.sql("SELECT * FROM desk.results WHERE id = ?").param(id).query((row, number) -> new Stored(id,
                row.getObject("question_id", UUID.class), row.getBoolean("official"), row.getString("figure"),
                row.getObject("version", Integer.class), row.getString("login"), row.getString("sql"),
                row.getString("columns"), row.getString("rows"),
                row.getBoolean("cut_off"), row.getObject("data_through", LocalDate.class))).optional();
    }
}
