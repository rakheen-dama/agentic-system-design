package com.agenticsystemdesign.dataanalystagent.oneoff;

import com.agenticsystemdesign.dataanalystagent.compile.OneOffQuery;
import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.gate.Gate;
import com.agenticsystemdesign.dataanalystagent.gate.GateException;
import com.agenticsystemdesign.dataanalystagent.gateway.Message;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffAnswer.Answered;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffAnswer.Asks;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffAnswer.GaveUp;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffAnswer.No;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffAnswer.TooSlow;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Has the model write a query, checks its plan, and only then runs it. What is wrong goes back to the model, twice. */
@Component
public class OneOffSql {

    private static final int ATTEMPTS = 3;

    private final SqlPrompt prompt;
    private final QueryWriter writer;
    private final PlanCheck check;
    private final Gate gate;

    OneOffSql(SqlPrompt prompt, QueryWriter writer, PlanCheck check, Gate gate) {
        this.prompt = prompt;
        this.writer = writer;
        this.check = check;
        this.gate = gate;
    }

    /** @throws GateException BUSY or AWAY: no fault of the query's */
    public OneOffAnswer answer(String question, Login login, Run run) {
        List<Message> messages = new ArrayList<>(prompt.messages(question));
        String problem = "";
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            ModelResponse reply = writer.write(run, messages);
            if (reply.finishReason() == FinishReason.LENGTH) { // half a query can be a valid one, without its WHERE
                return new GaveUp(attempt, "the query was too long");
            }
            String sql = prompt.statement(reply.content());
            if (sql.startsWith("NO:")) {
                return new No();
            }
            if (sql.startsWith("ASK:")) {
                return new Asks();
            }
            OneOffQuery query = new OneOffQuery(sql);
            try {
                Optional<String> multiplied = check.problem(gate.plan(query));
                if (multiplied.isEmpty()) {
                    return new Answered(gate.run(login, query));
                }
                problem = multiplied.get();
            } catch (GateException e) {
                switch (e.kind()) {
                    case REFUSED, TOO_BIG -> problem = "PostgreSQL refused it: " + e.getMessage();
                    case TOO_SLOW -> {
                        return new TooSlow();
                    }
                    case BUSY, AWAY -> throw e;
                }
            }
            run.record("QUERY_REFUSED", Map.of("sql", sql, "problem", problem));
            messages.add(reply.toMessage());
            messages.add(prompt.repair(problem));
        }
        return new GaveUp(ATTEMPTS, problem);
    }
}
