package com.agenticsystemdesign.dataanalystagent.gate;

import com.agenticsystemdesign.dataanalystagent.compile.OneOffQuery;
import com.agenticsystemdesign.dataanalystagent.compile.Query;
import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.gate.GateException.Kind;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The only way for a question to reach the database. Every call logs in anew, runs one read-only statement within the
 * time limit, and closes its connection: nothing that a query changes in its session is there for the next one.
 */
@Component
public class Gate {

    private static final Duration LIMIT = Duration.ofSeconds(5);
    private static final int MOST_ROWS = 200;
    private static final Set<String> NUMBERS_AND_BOOLEANS =
            Set.of("int2", "int4", "int8", "numeric", "float4", "float8", "bool");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Logins logins;
    private final Watchdog watchdog;
    private final Duration limit;

    @Autowired
    public Gate(Logins logins, Watchdog watchdog) {
        this(logins, watchdog, LIMIT);
    }

    Gate(Logins logins, Watchdog watchdog, Duration limit) {
        this.logins = logins;
        this.watchdog = watchdog;
        this.limit = limit;
    }

    public Ran run(Login login, Query query) {
        Table table = ask(logins.open(login), connection -> fetch(connection, query.sql()));
        return new Ran(login, query, table, Instant.now());
    }

    /** Postgres's plan, asked for by a login that sees no rows, whoever the question is from. */
    public JsonNode plan(OneOffQuery query) {
        String explained = ask(logins.open("plan"), connection -> {
            try (PreparedStatement explain = connection.prepareStatement("SELECT gate.explain_query(?)")) {
                explain.setString(1, query.sql());
                ResultSet answer = explain.executeQuery();
                answer.next();
                return answer.getString(1);
            }
        });
        return JSON.readTree(explained).path(0).path("Plan");
    }

    /** For the comparisons. It gives a bare table, which can't be saved as a result. */
    public Table compare(Comparison as, String sql) {
        return ask(logins.open(as.login), connection -> {
            try (Statement first = connection.createStatement()) {
                first.execute(as.first);
            }
            return fetch(connection, sql);
        });
    }

    /** The SQL travels as a value. In Postgres a cursor takes it, and a cursor takes one query that returns rows. */
    private static Table fetch(Connection connection, String sql) throws SQLException {
        try (PreparedStatement open = connection.prepareStatement("SELECT gate.open_query(?)");
             Statement fetch = connection.createStatement()) {
            open.setString(1, sql);
            open.execute();
            return read(fetch.executeQuery("FETCH FORWARD " + (MOST_ROWS + 1) + " FROM answer"));
        }
    }

    private static Table read(ResultSet row) throws SQLException {
        ResultSetMetaData about = row.getMetaData();
        List<Column> columns = new ArrayList<>();
        for (int i = 1; i <= about.getColumnCount(); i++) {
            columns.add(new Column(about.getColumnLabel(i), about.getColumnTypeName(i)));
        }
        List<List<Object>> rows = new ArrayList<>();
        while (rows.size() < MOST_ROWS && row.next()) {
            List<Object> cells = new ArrayList<>();
            for (int i = 1; i <= columns.size(); i++) {
                boolean asItIs = NUMBERS_AND_BOOLEANS.contains(columns.get(i - 1).type());
                cells.add(asItIs ? row.getObject(i) : row.getString(i)); // everything else as Postgres writes it
            }
            rows.add(cells);
        }
        return new Table(columns, rows, row.next());
    }

    private <T> T ask(Connection opened, Watchdog.Work<T> work) {
        try (opened) {
            return watchdog.within(limit, opened, connection -> {
                connection.setAutoCommit(false);
                connection.setReadOnly(true); // from here on: one transaction, and it is never committed
                return work.on(connection);
            });
        } catch (SQLException e) {
            throw because(e);
        }
    }

    private static GateException because(SQLException e) {
        String state = String.valueOf(e.getSQLState());
        if (e.getCause() instanceof LimitedSockets.TooMuch) {
            return new GateException(Kind.TOO_BIG, "the answer is larger than 5 MB");
        }
        if (state.startsWith("08") || state.startsWith("57P")) { // the connection is gone, or Postgres is stopping
            return new GateException(Kind.AWAY, "the database didn't answer");
        }
        String reason = String.valueOf(e.getMessage()).lines().findFirst().orElse("").replaceFirst("^ERROR: ", "");
        return new GateException(state.startsWith("53") ? Kind.TOO_BIG : Kind.REFUSED, reason); // 53: memory, disk
    }
}
