package com.agenticsystemdesign.dataanalystagent.desk;

import com.agenticsystemdesign.dataanalystagent.gate.GateException;
import com.agenticsystemdesign.dataanalystagent.gate.Logins;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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
        List<Cinema> all = new ArrayList<>();
        List<Cinema> seen = new ArrayList<>();
        try (Connection connection = logins.open(person.login());
             Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("""
                     SELECT cinema_id, name, region, login IS NOT NULL AS seen
                     FROM mart.cinemas LEFT JOIN mart.access USING (cinema_id) ORDER BY cinema_id""")) {
            while (row.next()) {
                Cinema cinema = new Cinema(row.getInt("cinema_id"), row.getString("name"), row.getString("region"));
                all.add(cinema);
                if (row.getBoolean("seen")) {
                    seen.add(cinema);
                }
            }
        } catch (SQLException e) {
            throw new GateException(GateException.Kind.AWAY, "the database didn't answer");
        }
        return new Sight(all, seen);
    }
}
