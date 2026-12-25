package com.agenticsystemdesign.dataanalystagent.gate;

import com.agenticsystemdesign.dataanalystagent.compile.OneOffQuery;
import com.agenticsystemdesign.dataanalystagent.compile.Query;
import com.agenticsystemdesign.dataanalystagent.desk.Login;
import tools.jackson.databind.JsonNode;

/** The only way for a question to reach the database. Every call has a connection of its own, and 5 seconds. */
public class Gate {

    public Ran run(Login login, Query query) {
        throw new UnsupportedOperationException("work package B");
    }

    /** Postgres's plan, asked for by a login that sees no rows, whoever the question is from. */
    public JsonNode plan(OneOffQuery query) {
        throw new UnsupportedOperationException("work package B");
    }

    /** For the comparisons. It gives a bare table, which can't be saved as a result. */
    public Table compare(Comparison as, String sql) {
        throw new UnsupportedOperationException("work package B");
    }
}
