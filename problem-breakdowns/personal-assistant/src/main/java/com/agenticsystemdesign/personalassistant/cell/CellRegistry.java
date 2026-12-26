package com.agenticsystemdesign.personalassistant.cell;

import com.agenticsystemdesign.personalassistant.broker.Broker;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The trusted plane's map from a user to their {@link Cell}: a small connection pool that logs in as the user's own
 * role, and a broker session bound to the user. Nothing in a cell can look up another user's cell: only the trusted
 * plane (front door, workers, broker) holds the registry.
 */
@Component
public class CellRegistry implements DisposableBean {

    /** How a connection attempt went: the isolation probe's answer. */
    public record ConnectionAttempt(String asRole, String database, boolean connected, String sqlState,
                                    String message) { }

    private record Credentials(String dbName, String role, String password) {

        @Override
        public String toString() {
            return "Credentials[" + role + "]"; // the password stays out of every log
        }
    }

    /** The server's superuser login (the control pool's): only the provisioner uses it. */
    record Superuser(String user, String password) {

        @Override
        public String toString() {
            return "Superuser[" + user + "]"; // the password stays out of every log
        }
    }

    private final JdbcClient control;
    private final String serverUrl;
    private final Superuser superuser;
    private final ObjectProvider<Broker> broker;
    private final Map<String, Cell> cells = new ConcurrentHashMap<>();
    private final Map<String, HikariDataSource> pools = new ConcurrentHashMap<>();
    private final List<Consumer<Cell>> listeners = new CopyOnWriteArrayList<>();

    CellRegistry(JdbcClient control, DataSource controlDataSource, ObjectProvider<Broker> broker) {
        this.control = control;
        HikariDataSource pool = hikari(controlDataSource);
        this.serverUrl = serverUrl(pool.getJdbcUrl());
        this.superuser = new Superuser(pool.getUsername(), pool.getPassword());
        this.broker = broker;
    }

    /**
     * The user's cell.
     *
     * @throws UnknownUserException if the user has none (not provisioned)
     */
    public Cell cell(String userId) {
        Cell open = cells.get(userId);
        if (open != null) {
            return open;
        }
        Cell created;
        synchronized (this) {
            open = cells.get(userId);
            if (open != null) {
                return open;
            }
            created = open(userId);
            cells.put(userId, created);
        }
        // The listeners (the workers) are told after the registry's lock is released: a listener takes its own lock,
        // and the workers take theirs before opening cells, so holding both here could deadlock.
        listeners.forEach(l -> l.accept(created));
        return created;
    }

    /** Users with a cell, in id order. */
    public List<String> users() {
        return control.sql("select user_id from cells order by user_id").query(String.class).list();
    }

    /** Called with each cell the first time it opens (the workers start its worker). */
    public void onOpen(Consumer<Cell> listener) {
        listeners.add(listener);
    }

    /**
     * Tries to connect to {@code database} as {@code asUser}'s role, and reports what Postgres said. The demo's
     * isolation probe: Jordan's role asking for Maya's database gets "permission denied" (SQLSTATE 42501).
     */
    public ConnectionAttempt attemptConnect(String asUser, String database) {
        Credentials c = credentials(asUser);
        try (Connection connection = DriverManager.getConnection(url(database), c.role(), c.password())) {
            return new ConnectionAttempt(c.role(), database, connection.isValid(2), null, "connected");
        } catch (SQLException e) {
            return new ConnectionAttempt(c.role(), database, false, e.getSQLState(), e.getMessage());
        }
    }

    /** The user's database name ({@code user_<id>}). */
    public String databaseOf(String userId) {
        return credentials(userId).dbName();
    }

    String url(String database) {
        return serverUrl + database;
    }

    Superuser superuser() {
        return superuser;
    }

    /** Brings a user's database up to the schema this version of the app needs. Does nothing if it already is. */
    void migrate(String database, String role, String password) {
        Flyway.configure()
                .dataSource(url(database), role, password)
                .locations("classpath:db/user")
                .load()
                .migrate();
    }

    private Cell open(String userId) {
        Credentials c = credentials(userId);
        migrate(c.dbName(), c.role(), c.password());   // the cell may be older than this version of the app
        var config = new HikariConfig();
        config.setJdbcUrl(url(c.dbName()));
        config.setUsername(c.role());
        config.setPassword(c.password());
        config.setMaximumPoolSize(4);
        // No idle connections kept: a user who isn't active costs the server nothing (with a pool per user, the
        // default of 4 idle each ran Postgres out of connection slots after ~20 benchmark trials).
        config.setMinimumIdle(0);
        config.setIdleTimeout(30_000);
        config.setPoolName("cell-" + userId);
        var pool = new HikariDataSource(config);
        pools.put(userId, pool);
        var cell = new Cell(userId, JdbcClient.create(pool),
                new TransactionTemplate(new DataSourceTransactionManager(pool)),
                () -> broker.getObject().sessionFor(userId));
        return cell;
    }

    private Credentials credentials(String userId) {
        return control.sql("select db_name, db_role, db_password from cells where user_id = :u").param("u", userId)
                .query((rs, n) -> new Credentials(rs.getString(1), rs.getString(2), rs.getString(3)))
                .optional().orElseThrow(() -> new UnknownUserException(userId));
    }

    /** {@code jdbc:postgresql://host:port/} of the control database's server: every user database is on it. */
    private static String serverUrl(String controlUrl) {
        int slash = controlUrl.indexOf('/', "jdbc:postgresql://".length());
        return controlUrl.substring(0, slash + 1);
    }

    private static HikariDataSource hikari(DataSource dataSource) {
        try {
            return dataSource.unwrap(HikariDataSource.class);
        } catch (SQLException e) {
            throw new IllegalStateException("the control DataSource is expected to be Hikari (Boot's default)", e);
        }
    }

    @Override
    public void destroy() {
        pools.values().forEach(HikariDataSource::close);
    }

    /** A user with no cell: never provisioned, or a typo. */
    public static class UnknownUserException extends RuntimeException {
        public UnknownUserException(String userId) {
            super("no cell for user " + userId);
        }
    }
}
