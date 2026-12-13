package com.agenticsystemdesign.evals.run;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.stereotype.Component;

/**
 * Exactly one runner per eval run: a Postgres session advisory lock on the run's id, held on a connection of its
 * own for the run's whole execution. Postgres releases a session lock when its connection ends, however it ends
 * (closed, the process killed, the network gone), so there is no lease to renew, no expiry to tune and no reaper.
 *
 * <p>The connection is opened directly, not borrowed from the pool: a pooled connection outlives {@code close()},
 * and its lock would outlive the runner.
 */
@Component
public class RunLock {

    private final JdbcConnectionDetails db;

    public RunLock(JdbcConnectionDetails db) {
        this.db = db;
    }

    /** The lock on one run, held until {@link #close()}. */
    public static final class Held implements AutoCloseable {

        private final Connection connection;

        private Held(Connection connection) {
            this.connection = connection;
        }

        /** False once the lock's connection is gone: another runner may own the run now, so stop. */
        public boolean stillHeld() {
            try {
                return connection.isValid(2);
            } catch (SQLException e) {
                return false;
            }
        }

        @Override
        public void close() {
            try {
                connection.close();
            } catch (SQLException ignored) {
                // Closing ends the session, and the lock with it, whether or not the close reports an error.
            }
        }
    }

    /** The lock on {@code runId}, or empty when another session holds it. Never waits. */
    public Optional<Held> tryAcquire(String runId) {
        Connection connection = null;
        try {
            connection = DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword());
            try (PreparedStatement lock = connection.prepareStatement(
                    "select pg_try_advisory_lock(hashtextextended(?, 0))")) {
                lock.setString(1, runId);
                try (ResultSet rs = lock.executeQuery()) {
                    rs.next();
                    if (rs.getBoolean(1)) {
                        return Optional.of(new Held(connection));
                    }
                }
            }
            connection.close();
            return Optional.empty();
        } catch (SQLException e) {
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException ignored) {
                    // the session ends either way
                }
            }
            throw new IllegalStateException("can't take the lock on run " + runId, e);
        }
    }
}
