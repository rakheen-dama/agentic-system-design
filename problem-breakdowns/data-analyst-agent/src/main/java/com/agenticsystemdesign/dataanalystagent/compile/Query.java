package com.agenticsystemdesign.dataanalystagent.compile;

/** SQL that the gate may run for a person: an agreed figure's, or a one-off that a model wrote. */
public sealed interface Query permits OfficialQuery, OneOffQuery {

    String sql();
}
