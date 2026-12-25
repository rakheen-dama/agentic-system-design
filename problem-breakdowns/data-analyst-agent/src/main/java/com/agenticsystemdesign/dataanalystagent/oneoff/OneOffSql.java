package com.agenticsystemdesign.dataanalystagent.oneoff;

import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.run.Run;

/** Has the model write a query, checks its plan, and runs it. At most three attempts. */
public class OneOffSql {

    /** @throws com.agenticsystemdesign.dataanalystagent.gate.GateException BUSY or AWAY: no fault of the query's */
    public OneOffAnswer answer(String question, Login login, Run run) {
        throw new UnsupportedOperationException("work package B");
    }
}
