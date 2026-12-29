package com.agenticsystemdesign.codeexecution.rival;

import com.agenticsystemdesign.codeexecution.shop.Customer;
import com.agenticsystemdesign.codeexecution.shop.CustomersBook;
import com.agenticsystemdesign.codeexecution.shop.Delivery;
import com.agenticsystemdesign.codeexecution.shop.VanApp;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.h2.api.ErrorCode;
import org.h2.jdbc.JdbcException;

/**
 * Runs one SELECT on a copy of both systems' rows, made for this query and gone after it. The database runs inside this
 * app: one function that computes for long isn't stopped, and a query can use up the app's memory.
 */
public final class QueryTool {

    /** Why there are no rows: never with a value out of one. */
    public static final class NoRows extends Exception {

        NoRows(String why) {
            super(why);
        }
    }

    private static final String URL = "jdbc:h2:mem:%s;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;"
            + "NON_KEYWORDS=DAY,VALUE";
    private static final int SECONDS = 3;
    private static final int SHOWN = 40;
    private static final int COUNTED = 10_000;

    private final VanApp van;
    private final CustomersBook book;

    public QueryTool(VanApp van, CustomersBook book) {
        this.van = van;
        this.book = book;
    }

    public String query(String sql) throws NoRows {
        String one = sql.strip().replaceFirst(";$", "");
        if (one.contains(";")) {
            throw new NoRows("only one statement, and no semicolon in it");
        }
        String url = URL.formatted(UUID.randomUUID());
        String password = UUID.randomUUID().toString();
        try (Connection owner = DriverManager.getConnection(url, "owner", UUID.randomUUID().toString())) {
            fill(owner, password);
            try (Connection reader = DriverManager.getConnection(url, "reader", password)) {
                return run(reader, one);
            }
        } catch (SQLException | OutOfMemoryError e) { // some functions ask for all their memory at once
            throw new NoRows("it stopped while it ran");
        }
    }

    private static String run(Connection reader, String sql) throws SQLException, NoRows {
        try (PreparedStatement query = prepare(reader, sql)) {
            query.setQueryTimeout(SECONDS);
            return text(query.executeQuery());
        } catch (SQLException e) {
            throw new NoRows(switch (e.getErrorCode()) {
                case ErrorCode.STATEMENT_WAS_CANCELED -> "it took longer than " + SECONDS + " seconds";
                case ErrorCode.MUST_GROUP_BY_COLUMN_1 -> ((JdbcException) e).getOriginalMessage();
                default -> isAboutAValue(e) ? "a value couldn't be used as that type" : "it stopped while it ran";
            });
        }
    }

    /** Until a statement is prepared, no row has been read, so the database may say in its own words what is wrong. */
    private static PreparedStatement prepare(Connection reader, String sql) throws NoRows {
        try {
            return reader.prepareStatement(sql);
        } catch (SQLException e) {
            throw new NoRows(isAboutAValue(e) ? "a value couldn't be used as that type"
                    : ((JdbcException) e).getOriginalMessage());
        }
    }

    /** SQL's class 22: the only errors that quote a value. */
    private static boolean isAboutAValue(SQLException e) {
        return String.valueOf(e.getSQLState()).startsWith("22");
    }

    private void fill(Connection owner, String password) throws SQLException {
        try (var sql = owner.createStatement()) {
            sql.execute("create table customers(id varchar primary key, name varchar, village varchar, box varchar, "
                    + "since date, note varchar)");
            sql.execute("create table deliveries(id int primary key, day date, round varchar, customer varchar "
                    + "references customers, week int, due time, minutes_late int, late boolean)");
            sql.execute("create user reader password '" + password + "'");
            sql.execute("grant select on deliveries, customers to reader");
        }
        for (Customer c : book.all()) {
            insert(owner, "customers", c.id(), c.name(), c.village(), c.box(), c.since(), c.note());
        }
        for (Delivery d : van.all()) {
            insert(owner, "deliveries", d.id(), d.day(), d.round(), d.customer(), d.week(), d.due(), d.minutesLate(),
                    d.late());
        }
    }

    private static void insert(Connection owner, String table, Object... values) throws SQLException {
        String marks = String.join(", ", Collections.nCopies(values.length, "?"));
        try (PreparedStatement row = owner.prepareStatement("insert into " + table + " values (" + marks + ")")) {
            for (int i = 0; i < values.length; i++) {
                row.setObject(i + 1, values[i]);
            }
            row.execute();
        }
    }

    private static String text(ResultSet rows) throws SQLException {
        ResultSetMetaData about = rows.getMetaData();
        List<Integer> columns = IntStream.rangeClosed(1, about.getColumnCount()).boxed().toList();
        StringBuilder out = new StringBuilder();
        for (int column : columns) {
            out.append(column > 1 ? " | " : "").append(about.getColumnLabel(column));
        }
        int count = 0;
        while (count < COUNTED && rows.next()) {
            if (++count <= SHOWN) {
                for (int column : columns) {
                    out.append(column > 1 ? " | " : "\n").append(cell(rows.getObject(column)));
                }
            }
        }
        String all = count == COUNTED ? "10,000 or more rows" : count + (count == 1 ? " row" : " rows");
        return count == 0 ? "None: no row matches."
                : out + "\n" + all + (count > SHOWN ? ", the first " + SHOWN + " shown" : "");
    }

    private static String cell(Object value) {
        return switch (value) {
            case null -> "-";
            case Double number when !Double.isFinite(number) -> number.toString();
            case Double number -> rounded(BigDecimal.valueOf(number));
            case BigDecimal number -> rounded(number);
            default -> value.toString();
        };
    }

    private static String rounded(BigDecimal number) {
        return number.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
}
