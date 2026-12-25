package com.agenticsystemdesign.dataanalystagent.gate;

import com.agenticsystemdesign.dataanalystagent.gate.GateException.Kind;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The clock, outside the session that it watches: no setting in there can stop it. When time is up it drops our side of
 * the connection, which frees the caller whatever Postgres is doing, and then has another login end the session.
 */
@Component
class Watchdog {

    private static final Logger LOG = LoggerFactory.getLogger(Watchdog.class);

    interface Work<T> {
        T on(Connection connection) throws SQLException;
    }

    private final Logins logins;
    private final ScheduledExecutorService clock =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("gate-clock").factory());
    /** Not the clock's thread: logging in takes time, and other questions' time runs out meanwhile. */
    private final ExecutorService ender =
            Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("gate-ender").factory());

    Watchdog(Logins logins) {
        this.logins = logins;
    }

    /** @throws GateException TOO_SLOW if the time is up. Only then is the session ended, and then always. */
    <T> T within(Duration limit, Connection connection, Work<T> work) throws SQLException {
        int session = connection.unwrap(PGConnection.class).getBackendPID();
        AtomicBoolean over = new AtomicBoolean(); // the work and the clock both try to set it, and one of them does
        Future<?> alarm = clock.schedule(() -> {
            if (over.compareAndSet(false, true)) {
                stop(connection, session);
            }
        }, limit.toMillis(), TimeUnit.MILLISECONDS);
        try {
            T answer = work.on(connection);
            if (over.compareAndSet(false, true)) {
                return answer;
            }
        } catch (SQLException e) {
            if (over.compareAndSet(false, true)) {
                throw e;
            }
        } finally {
            over.set(true);
            alarm.cancel(false);
        }
        throw new GateException(Kind.TOO_SLOW, "no answer within " + limit.toSeconds() + " seconds");
    }

    private void stop(Connection connection, int session) {
        try {
            connection.abort(Runnable::run);
        } catch (SQLException e) {
            LOG.warn("couldn't drop the connection of session {}: {}", session, e.getMessage());
        }
        ender.execute(() -> end(session));
    }

    /** Postgres uses a number again only after tens of thousands of other sessions, so this is still ours. */
    private void end(int session) {
        try (Connection connection = logins.open("app");
             PreparedStatement end = connection.prepareStatement("SELECT pg_terminate_backend(?)")) {
            end.setInt(1, session);
            end.execute();
        } catch (GateException | SQLException e) {
            LOG.warn("couldn't end session {}: {}", session, e.getMessage());
        }
    }
}
