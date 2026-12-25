package com.agenticsystemdesign.dataanalystagent.desk;

import com.agenticsystemdesign.dataanalystagent.gate.GateException;
import com.agenticsystemdesign.dataanalystagent.gate.Logins;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;

/** Who works here, and which login their questions run under. It never depends on what a question says. */
@Component
public class People {

    private static final List<Person> PEOPLE = List.of(new Person("Edda", Login.ALL),
            new Person("Piers", Login.COAST), new Person("Nell", Login.INLAND));

    private final Logins logins;

    public People(Logins logins) {
        this.logins = logins;
    }

    public Optional<Person> find(String name) {
        return PEOPLE.stream().filter(person -> person.name().equals(name)).findFirst();
    }

    /** Asks the database under the person's own login: the policy on {@code mart.access} leaves only its lines. */
    public Sight sight(Person person) {
        record Line(Cinema cinema, boolean seen) { }
        try (Connection connection = logins.open(person.login())) {
            List<Line> lines = JdbcClient.create(new SingleConnectionDataSource(connection, true)).sql("""
                    SELECT cinema_id, name, region, login IS NOT NULL AS seen
                    FROM mart.cinemas LEFT JOIN mart.access USING (cinema_id) ORDER BY cinema_id""").query((row, number) ->
                    new Line(new Cinema(row.getInt(1), row.getString(2), row.getString(3)), row.getBoolean(4))).list();
            return new Sight(lines.stream().map(Line::cinema).toList(),
                    lines.stream().filter(Line::seen).map(Line::cinema).toList());
        } catch (SQLException | DataAccessException e) {
            throw new GateException(GateException.Kind.AWAY, "the database didn't answer");
        }
    }
}
