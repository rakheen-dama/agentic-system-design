package com.agenticsystemdesign.dataanalystagent.gate;

import com.agenticsystemdesign.dataanalystagent.desk.DeskProperties;
import com.agenticsystemdesign.dataanalystagent.desk.Login;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Properties;
import org.springframework.stereotype.Component;

/** Opens connections as the database's logins. No pool: what a question changes in its session ends with it. */
@Component
public class Logins {

    private static final String TOO_MANY_CONNECTIONS = "53300";

    private final DeskProperties desk;

    public Logins(DeskProperties desk) {
        this.desk = desk;
    }

    /**
     * The caller closes it.
     *
     * @throws GateException BUSY if this login has no connection free, AWAY if the database can't be reached
     */
    public Connection open(Login login) {
        return open(login.name().toLowerCase(Locale.ROOT));
    }

    /** @param name a login without its {@code desk_}, such as "plan" */
    Connection open(String name) {
        Properties login = new Properties();
        login.setProperty("user", "desk_" + name);
        login.setProperty("password", desk.passwords().get(name));
        login.setProperty("loginTimeout", "5");
        login.setProperty("socketFactory", LimitedSockets.class.getName());
        // Postgres looks every second whether we are still there, so that no query outlives a crash of this app. But a
        // query can switch that off: the watchdog doesn't rely on it.
        login.setProperty("options", "-c client_connection_check_interval=1000");
        try {
            return DriverManager.getConnection(desk.databaseUrl(), login);
        } catch (SQLException e) {
            throw TOO_MANY_CONNECTIONS.equals(e.getSQLState())
                    ? new GateException(GateException.Kind.BUSY, "too many questions at once, try again in a moment")
                    : new GateException(GateException.Kind.AWAY, "the database can't be reached");
        }
    }
}
