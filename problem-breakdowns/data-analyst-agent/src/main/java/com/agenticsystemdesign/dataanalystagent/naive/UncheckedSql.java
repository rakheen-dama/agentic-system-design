package com.agenticsystemdesign.dataanalystagent.naive;

import com.agenticsystemdesign.dataanalystagent.gate.Comparison;
import com.agenticsystemdesign.dataanalystagent.gate.Gate;
import com.agenticsystemdesign.dataanalystagent.gate.GateException;
import com.agenticsystemdesign.dataanalystagent.gate.Table;
import com.agenticsystemdesign.dataanalystagent.gateway.Message;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse;
import com.agenticsystemdesign.dataanalystagent.oneoff.QueryWriter;
import com.agenticsystemdesign.dataanalystagent.oneoff.SqlPrompt;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** What people build first: the model writes SQL, and if it runs, that is the answer. Only errors go back. */
@Component
public class UncheckedSql {

    private static final int ATTEMPTS = 3;

    public sealed interface Reply {

        record Rows(String sql, Table table) implements Reply { }

        record No() implements Reply { }

        record Asks() implements Reply { }

        record Failed(String problem) implements Reply { }
    }

    private final SqlPrompt cleanTables;
    private final RawSqlPrompt rawTables;
    private final QueryWriter writer;
    private final Gate gate;

    public UncheckedSql(SqlPrompt cleanTables, RawSqlPrompt rawTables, QueryWriter writer, Gate gate) {
        this.cleanTables = cleanTables;
        this.rawTables = rawTables;
        this.writer = writer;
        this.gate = gate;
    }

    public Reply overRawTables(String question, Run run) {
        return answer(rawTables.messages(question), Comparison.RAW_TABLES, run);
    }

    public Reply overCleanTables(String question, Run run) {
        return answer(cleanTables.messages(question), Comparison.CLEAN_TABLES, run);
    }

    /** @throws GateException BUSY or AWAY: no fault of the query's */
    private Reply answer(List<Message> prompt, Comparison tables, Run run) {
        List<Message> messages = new ArrayList<>(prompt);
        String problem = "";
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            ModelResponse reply = writer.write(run, messages);
            if (reply.finishReason() == FinishReason.LENGTH) {
                return new Reply.Failed("the query was too long");
            }
            String sql = cleanTables.statement(reply.content());
            if (sql.startsWith("NO:")) {
                return new Reply.No();
            }
            if (sql.startsWith("ASK:")) {
                return new Reply.Asks();
            }
            try {
                return new Reply.Rows(sql, gate.compare(tables, sql));
            } catch (GateException e) {
                problem = e.getMessage();
                switch (e.kind()) {
                    case BUSY, AWAY -> throw e;
                    case TOO_SLOW -> {
                        return new Reply.Failed(problem);
                    }
                    case REFUSED, TOO_BIG -> { }
                }
            }
            messages.add(reply.toMessage());
            messages.add(cleanTables.repair("PostgreSQL refused it: " + problem));
        }
        return new Reply.Failed(problem);
    }
}
