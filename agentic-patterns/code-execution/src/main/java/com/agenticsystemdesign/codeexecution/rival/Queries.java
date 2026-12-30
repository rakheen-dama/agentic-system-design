package com.agenticsystemdesign.codeexecution.rival;

import com.agenticsystemdesign.codeexecution.analyst.Attempt;
import com.agenticsystemdesign.codeexecution.analyst.Language;
import com.agenticsystemdesign.codeexecution.sandbox.Ending;
import com.agenticsystemdesign.codeexecution.tools.Reads;
import java.util.List;

/** The rival: SQL over one database, which somebody has to fill from both systems and keep fresh. */
public final class Queries implements Language {

    private final QueryTool tool;

    public Queries(QueryTool tool) {
        this.tool = tool;
    }

    @Override
    public String noun() {
        return "query";
    }

    @Override
    public String block() {
        return "sql";
    }

    @Override
    public String prompt() {
        return QueryPrompt.TEXT;
    }

    @Override
    public Attempt run(String code) {
        try {
            return new Attempt(code, Ending.FINISHED, tool.query(code), null, null, 0, Reads.NONE, List.of());
        } catch (QueryTool.NoRows e) {
            return new Attempt(code, Ending.FAILED, "", e.getMessage(), e.database(), 0, Reads.NONE, List.of());
        }
    }
}
