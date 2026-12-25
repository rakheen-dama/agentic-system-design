package com.agenticsystemdesign.dataanalystagent.gate;

import com.agenticsystemdesign.dataanalystagent.compile.Query;
import com.agenticsystemdesign.dataanalystagent.desk.Login;
import java.time.Instant;

/** A query, the login it ran under and what came back. Only {@link Gate} makes one, so the three belong together. */
public final class Ran {

    private final Login login;
    private final Query query;
    private final Table table;
    private final Instant at;

    Ran(Login login, Query query, Table table, Instant at) {
        this.login = login;
        this.query = query;
        this.table = table;
        this.at = at;
    }

    public Login login() {
        return login;
    }

    public Query query() {
        return query;
    }

    public Table table() {
        return table;
    }

    public Instant at() {
        return at;
    }
}
