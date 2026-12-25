package com.agenticsystemdesign.dataanalystagent.compile;

import com.agenticsystemdesign.dataanalystagent.read.Reading;

/** The SQL of an agreed figure. Only {@link Compiler} makes one, from a {@link Reading}. */
public final class OfficialQuery implements Query {

    private final Reading reading;
    private final String sql;

    private OfficialQuery(Reading reading, String sql) {
        this.reading = reading;
        this.sql = sql;
    }

    static OfficialQuery of(Reading reading, String sql) {
        return new OfficialQuery(reading, sql);
    }

    @Override
    public String sql() {
        return sql;
    }

    public Reading reading() {
        return reading;
    }
}
