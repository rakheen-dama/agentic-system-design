package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.CaseEvent;
import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.EventDraft;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.resolution.ActionView;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Plumbing: appends case events with payloads built from name/value pairs. */
@Component
class CaseEventWriter {

    private final CaseEventLog log;
    private final JsonMapper json;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    CaseEventWriter(CaseEventLog log, JsonMapper json, JdbcClient jdbc, TransactionTemplate tx) {
        this.log = log;
        this.json = json;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    CaseEvent append(String caseId, EventType type, String author, String dedupeKey, Object... namesAndValues) {
        return log.append(new EventDraft(caseId, type, author, dedupeKey, tree(namesAndValues)));
    }

    EventDraft draft(String caseId, EventType type, String author, String dedupeKey, Object... namesAndValues) {
        return new EventDraft(caseId, type, author, dedupeKey, tree(namesAndValues));
    }

    /**
     * Appends the agent's output of one step, all of it or none, unless a rep owns the case. The owner is read under
     * the case row's lock, the lock a rep's assignment takes to write it: an output either commits before the
     * assignment or is dropped.
     */
    boolean appendUnlessRepOwns(String caseId, List<EventDraft> drafts) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            String owner = jdbc.sql("select owner from cases where case_id = :c for update").param("c", caseId)
                    .query(String.class).single();
            if ("REP".equals(owner)) {
                return false;
            }
            drafts.forEach(log::append); // joins this transaction
            return true;
        }));
    }

    /** The customer-visible card of an action: what it is, how much, and where it stands. */
    void actionUpdated(String caseId, ActionView a, String dedupeKey) {
        append(caseId, EventType.ACTION_UPDATED, "system", dedupeKey,
                "action_id", a.actionId(), "status", a.status().name(), "order_id", a.orderId(),
                "item_id", a.itemId(), "item_name", a.itemName(), "amount_usd", a.amountUsd(),
                "binding_hash", a.bindingHash(), "detail", a.detail());
    }

    JsonNode tree(Object... namesAndValues) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            fields.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return json.valueToTree(fields);
    }

    String text(Object... namesAndValues) {
        return tree(namesAndValues).toString();
    }

    JsonNode parse(String text) {
        return json.readTree(text);
    }
}
