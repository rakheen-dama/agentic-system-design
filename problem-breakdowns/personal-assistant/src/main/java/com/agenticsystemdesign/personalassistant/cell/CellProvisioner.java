package com.agenticsystemdesign.personalassistant.cell;

import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HexFormat;
import java.util.regex.Pattern;
import org.postgresql.PGConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Component 2: gives a user their cell. Guarantee: <b>a user's role can connect to that user's database and no
 * other</b>. Postgres enforces it, not the app's queries:
 * <ul>
 *   <li>{@code CONNECT} on every database is revoked from {@code PUBLIC} (the control database, {@code postgres}, each
 *       user's), so a role can connect only where it was granted (or owns);</li>
 *   <li>each user's database is owned by their own LOGIN role, which has no other grants, no superuser, no
 *       CREATEDB/CREATEROLE.</li>
 * </ul>
 * So a bug that hands Maya's task to Jordan's worker finds an empty database, and a query for Maya's database from
 * Jordan's role is refused at login ({@code CellRegistry.attemptConnect}).
 *
 * <p>The provisioner runs as the server's superuser: laptop stand-in for a separate, privileged provisioning service.
 */
@Component
public class CellProvisioner {

    private static final Pattern USER_ID = Pattern.compile("[a-z][a-z0-9_]{0,40}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient control;
    private final CellRegistry registry;
    private volatile boolean lockedDown;

    CellProvisioner(JdbcClient control, CellRegistry registry) {
        this.control = control;
        this.registry = registry;
    }

    /** The user's cell, provisioned first if they have none. Idempotent. */
    public synchronized Cell provision(String userId, String displayName, String email) {
        if (!USER_ID.matcher(userId).matches()) {
            throw new IllegalArgumentException("user ids are lowercase letters, digits and _: " + userId);
        }
        lockDownServer();
        control.sql("insert into users (user_id, display_name, email) values (:u, :n, :e) on conflict do nothing")
                .param("u", userId).param("n", displayName).param("e", email).update();
        boolean exists = control.sql("select exists (select 1 from cells where user_id = :u)").param("u", userId)
                .query(Boolean.class).single();
        if (!exists) {
            String role = "cell_" + userId;
            String db = "user_" + userId;
            byte[] secret = new byte[16];
            RANDOM.nextBytes(secret);
            String password = HexFormat.of().formatHex(secret);
            // DDL takes no bind parameters: the names are checked against USER_ID above.
            control.sql("drop database if exists " + db).update(); // a half-provisioned leftover
            control.sql("drop role if exists " + role).update();
            control.sql("create role " + role + " login nosuperuser nocreatedb nocreaterole noinherit").update();
            setPassword(role, password);
            control.sql("create database " + db + " owner " + role).update();
            control.sql("revoke all on database " + db + " from public").update();
            createExtensions(db);
            registry.migrate(db, role, password);
            control.sql("insert into cells (user_id, db_name, db_role, db_password) values (:u, :d, :r, :p)")
                    .param("u", userId).param("d", db).param("r", role).param("p", password).update();
        }
        return registry.cell(userId);
    }

    /** Once per process: no role connects to the control database, {@code postgres} or {@code template1} unless granted. */
    private void lockDownServer() {
        if (lockedDown) {
            return;
        }
        String self = control.sql("select current_database()").query(String.class).single();
        control.sql("revoke connect on database " + quoteIdent(self) + " from public").update();
        control.sql("revoke connect on database postgres from public").update();
        control.sql("revoke connect on database template1 from public").update();
        lockedDown = true;
    }

    /** The driver sends only a hash of it. In the SQL it could be quoted by an error or by the server's log. */
    private void setPassword(String role, String password) {
        var superuser = registry.superuser();
        try (Connection c = DriverManager.getConnection(registry.url("postgres"), superuser.user(), superuser.password())) {
            c.unwrap(PGConnection.class).alterUserPassword(role, password.toCharArray(), "scram-sha-256");
        } catch (SQLException e) {
            throw new IllegalStateException("can't set the password of " + role + ": SQL state " + e.getSQLState());
        }
    }

    /** pgvector, in the new database, as superuser (the cell's role may not create extensions). */
    private void createExtensions(String db) {
        var superuser = registry.superuser();
        try (Connection c = DriverManager.getConnection(registry.url(db), superuser.user(), superuser.password());
             Statement s = c.createStatement()) {
            s.execute("create extension if not exists vector");
        } catch (SQLException e) {
            throw new IllegalStateException("can't create extensions in " + db, e);
        }
    }

    private static String quoteIdent(String name) {
        return '"' + name.replace("\"", "\"\"") + '"';
    }
}
