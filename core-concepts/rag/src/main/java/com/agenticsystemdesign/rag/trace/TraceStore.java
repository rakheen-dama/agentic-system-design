package com.agenticsystemdesign.rag.trace;

import com.agenticsystemdesign.rag.answer.AskObserver;
import com.agenticsystemdesign.rag.answer.AskResult;
import com.agenticsystemdesign.rag.budget.RunBudget.RunTotals;
import com.agenticsystemdesign.rag.investigate.Investigation;
import com.agenticsystemdesign.rag.investigate.InvestigationObserver;
import com.agenticsystemdesign.rag.retrieve.ContextSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One row per question or investigation: where the time went (stage by stage), what reached the prompt (doc,
 * revision, section, tokens; never the passage text), what came out and what it cost. This is what the lesson says
 * to look at before changing the design: "record how long each step takes". A trace names documents the asker could
 * read, so only the asker may read it back.
 */
@Component
public class TraceStore implements AskObserver, InvestigationObserver {

    private static final JsonMapper JSON = JsonMapper.shared();

    private final JdbcClient jdbc;

    public TraceStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void onAsk(AskResult r) {
        Map<String, Object> outcome = new LinkedHashMap<>();
        outcome.put("answer", r.answer().text());
        outcome.put("citations", r.answer().citations());
        outcome.put("missing", r.answer().missing());
        outcome.put("droppedLabels", r.answer().droppedLabels());
        outcome.put("unverifiedQuotes", r.answer().unverifiedQuotes());
        save(r.traceId(), "ask", r.userId(), r.answer().question(), r.answer().searchText(), r.stages(),
                context(r.context()), outcome, r.totals());
    }

    @Override
    public void onInvestigation(Investigation i) {
        Map<String, Object> outcome = new LinkedHashMap<>();
        outcome.put("outcome", i.outcome());
        outcome.put("stopReason", i.stopReason());
        outcome.put("modelTurns", i.modelTurns());
        outcome.put("answer", i.answer() == null ? null : i.answer().text());
        outcome.put("citations", i.answer() == null ? List.of() : i.answer().citations());
        outcome.put("events", i.events());
        save(i.traceId(), "investigation", i.userId(), i.question(), null, i.stages(), null, outcome, i.totals());
    }

    private void save(String traceId, String kind, String userId, String question, String searchQuery,
                      List<Stages.Stage> stages, Object context, Object outcome, RunTotals totals) {
        jdbc.sql("""
                        INSERT INTO traces (trace_id, kind, user_id, question, search_query, stages, context, outcome,
                                            input_tokens, output_tokens, cost_usd)
                        VALUES (:id, :kind, :user, :question, :search, :stages::jsonb, :context::jsonb,
                                :outcome::jsonb, :in, :out, :cost)
                        ON CONFLICT (trace_id) DO NOTHING""")
                .param("id", traceId).param("kind", kind).param("user", userId).param("question", question)
                .param("search", searchQuery).param("stages", JSON.writeValueAsString(stages))
                .param("context", context == null ? null : JSON.writeValueAsString(context))
                .param("outcome", JSON.writeValueAsString(outcome))
                .param("in", totals == null ? 0 : totals.inputTokens())
                .param("out", totals == null ? 0 : totals.outputTokens())
                .param("cost", totals == null ? 0 : totals.costUsd())
                .update();
    }

    /** What reached the prompt, without the text: enough to reopen each passage at its revision. */
    private static Map<String, Object> context(ContextSet c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tokens", c.tokens());
        m.put("budgetTokens", c.budgetTokens());
        m.put("passages", c.passages().stream().map(p -> Map.of("label", p.label(), "doc", p.docId(),
                "revision", p.revision(), "section", p.heading(), "tokens", p.tokens())).toList());
        m.put("ranked", c.ranked().stream().limit(10).map(k -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("doc", k.docId());
            row.put("section", k.heading());
            row.put("keywordRank", k.keywordRank());
            row.put("vectorRank", k.vectorRank());
            row.put("rerankScore", k.rerankScore());
            return row;
        }).toList());
        m.put("cut", c.cut().size());
        return m;
    }

    /** The trace, only for the user who asked. */
    public Optional<Map<String, Object>> find(String traceId, String userId) {
        return jdbc.sql("""
                        SELECT trace_id, kind, user_id, question, search_query, stages, context, outcome,
                               input_tokens, output_tokens, cost_usd, created_at
                        FROM traces WHERE trace_id = ? AND user_id = ?""")
                .params(traceId, userId)
                .query((rs, n) -> {
                    Map<String, Object> t = new LinkedHashMap<>();
                    t.put("traceId", rs.getString("trace_id"));
                    t.put("kind", rs.getString("kind"));
                    t.put("question", rs.getString("question"));
                    t.put("searchQuery", rs.getString("search_query"));
                    t.put("stages", json(rs.getString("stages")));
                    t.put("context", json(rs.getString("context")));
                    t.put("outcome", json(rs.getString("outcome")));
                    t.put("inputTokens", rs.getInt("input_tokens"));
                    t.put("outputTokens", rs.getInt("output_tokens"));
                    t.put("costUsd", rs.getBigDecimal("cost_usd"));
                    t.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
                    return t;
                })
                .optional();
    }

    private static JsonNode json(String s) {
        return s == null ? null : JSON.readTree(s);
    }
}
