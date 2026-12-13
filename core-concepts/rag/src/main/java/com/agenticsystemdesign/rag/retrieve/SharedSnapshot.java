package com.agenticsystemdesign.rag.retrieve;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Two connections that read one and the same snapshot of the database, so the keyword and the vector search can
 * run in parallel and still agree on what the index is.
 *
 * <p>Why it matters: a publish replaces a document's build in one transaction. Two searches on two ordinary
 * connections could straddle it: BM25 finds the old build's chunks, the vector search the new build's, and the
 * parent fetch finds the old build already deleted. One connection would be consistent but serial.
 *
 * <p>How: connection A opens a read-only REPEATABLE READ transaction and exports its snapshot
 * ({@code SELECT pg_export_snapshot()}); connection B opens the same kind of transaction and adopts it
 * ({@code SET TRANSACTION SNAPSHOT '<id>'}) as its first statement. From then on both see exactly the database
 * as it was at the export, whatever commits meanwhile. This is how {@code pg_dump --jobs} reads one consistent
 * database with several workers. The snapshot lives as long as A's transaction, so B must adopt it while A is
 * open: {@link #open} does both before returning. Both transactions are read-only and rolled back on close.
 */
final class SharedSnapshot implements AutoCloseable {

    /** What Postgres returns, e.g. {@code 00000003-0000001B-1}; checked because it is spliced into SQL. */
    private static final Pattern SNAPSHOT_ID = Pattern.compile("[0-9A-F]+-[0-9A-F]+(-[0-9]+)?");

    private final Connection a;
    private final Connection b;
    private final String snapshotId;

    private SharedSnapshot(Connection a, Connection b, String snapshotId) {
        this.a = a;
        this.b = b;
        this.snapshotId = snapshotId;
    }

    static SharedSnapshot open(DataSource dataSource) {
        return open(dataSource, () -> { });
    }

    /** @param afterExport runs between the export and the adoption (a test commits a publish there) */
    static SharedSnapshot open(DataSource dataSource, Runnable afterExport) {
        Connection a = null;
        Connection b = null;
        try {
            a = dataSource.getConnection(); // assigned before it is configured, so a failure still closes it
            readOnlyRepeatableRead(a);
            String id = JdbcClient.create(single(a)).sql("SELECT pg_export_snapshot()").query(String.class).single();
            if (!SNAPSHOT_ID.matcher(id).matches()) {
                throw new IllegalStateException("unexpected snapshot id: " + id);
            }
            afterExport.run();
            b = dataSource.getConnection();
            readOnlyRepeatableRead(b);
            try (Statement s = b.createStatement()) {
                s.execute("SET TRANSACTION SNAPSHOT '" + id + "'");
            }
            return new SharedSnapshot(a, b, id);
        } catch (SQLException | RuntimeException e) {
            closeQuietly(b);
            closeQuietly(a);
            throw new DataAccessResourceFailureException("couldn't open a shared snapshot", e);
        }
    }

    /** The exporting connection. */
    JdbcClient first() {
        return JdbcClient.create(single(a));
    }

    /** The connection that adopted the snapshot. */
    JdbcClient second() {
        return JdbcClient.create(single(b));
    }

    String id() {
        return snapshotId;
    }

    /** Applies a setting for this snapshot's transactions only ({@code SET LOCAL}), on both connections. */
    void setLocal(String setting, String value) {
        for (JdbcClient jdbc : new JdbcClient[] {first(), second()}) {
            jdbc.sql("SELECT set_config(?, ?, true)").params(setting, value).query(String.class).single();
        }
    }

    @Override
    public void close() {
        // B first: it borrowed A's snapshot. Read-only, so rolling back loses nothing.
        closeQuietly(b);
        closeQuietly(a);
    }

    /** JDBC's way of saying BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY (the pool resets both on return). */
    private static Connection readOnlyRepeatableRead(Connection c) throws SQLException {
        c.setAutoCommit(false);
        c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        c.setReadOnly(true);
        return c;
    }

    private static SingleConnectionDataSource single(Connection c) {
        return new SingleConnectionDataSource(c, true);
    }

    private static void closeQuietly(Connection c) {
        if (c == null) {
            return;
        }
        try (c) {
            c.rollback();
        } catch (SQLException ignored) {
            // the pool discards a broken connection
        }
    }
}
