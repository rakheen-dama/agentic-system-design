package com.agenticsystemdesign.dataanalystagent.oneoff;

import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.gate.Logins;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.stereotype.Component;

/** What the plan check has to know about the database. It is read once, at the start. */
@Component
@DependsOnDatabaseInitialization
class Schema {

    /** Each clean table, with itself and every table that its foreign keys lead to, over any number of steps. */
    private static final String FOREIGN_KEYS = """
            WITH RECURSIVE leads (from_table, to_table) AS (
              SELECT oid, oid FROM pg_class WHERE relnamespace = 'mart'::regnamespace AND relkind = 'r'
              UNION SELECT from_table, confrelid FROM leads JOIN pg_constraint ON conrelid = to_table AND contype = 'f')
            SELECT f.relname, t.relname
            FROM leads JOIN pg_class f ON f.oid = from_table JOIN pg_class t ON t.oid = to_table""";

    /** Without the "hypothetical" ones: {@code rank()} and its like are window functions first, and add nothing up. */
    private static final String AGGREGATES =
            "SELECT proname, proname FROM pg_aggregate JOIN pg_proc p ON p.oid = aggfnoid WHERE aggkind <> 'h'";

    private final Map<String, Set<String>> leadsTo;
    private final Set<String> aggregates;

    @Autowired
    Schema(Logins logins) throws SQLException {
        try (Connection connection = logins.open(Login.ALL); Statement statement = connection.createStatement()) {
            leadsTo = pairs(statement, FOREIGN_KEYS);
            aggregates = pairs(statement, AGGREGATES).keySet();
        }
    }

    Schema(Map<String, Set<String>> leadsTo, Set<String> aggregates) {
        this.leadsTo = leadsTo;
        this.aggregates = aggregates;
    }

    boolean hasTable(String name) {
        return leadsTo.containsKey(name);
    }

    /** Whether each row of {@code table} belongs to exactly one row of every one of the others. */
    boolean leadsToAll(String table, Set<String> others) {
        return leadsTo.get(table).containsAll(others);
    }

    boolean isAggregate(String function) {
        return aggregates.contains(function);
    }

    private static Map<String, Set<String>> pairs(Statement statement, String query) throws SQLException {
        Map<String, Set<String>> pairs = new HashMap<>();
        try (ResultSet row = statement.executeQuery(query)) {
            while (row.next()) {
                pairs.computeIfAbsent(row.getString(1), name -> new HashSet<>()).add(row.getString(2));
            }
        }
        return pairs;
    }
}
