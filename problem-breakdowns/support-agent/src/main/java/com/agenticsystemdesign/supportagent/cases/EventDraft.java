package com.agenticsystemdesign.supportagent.cases;

import tools.jackson.databind.JsonNode;

/**
 * An event to append. {@code dedupeKey} makes the append idempotent: a retried activity that appends the same key
 * gets the first event back (e.g. {@code msg/<client message id>}, {@code t3/s2/model}, {@code t3/s2/call_7/result}).
 */
public record EventDraft(String caseId, EventType type, String author, String dedupeKey, JsonNode payload) { }
