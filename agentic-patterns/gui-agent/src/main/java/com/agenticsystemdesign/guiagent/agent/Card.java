package com.agenticsystemdesign.guiagent.agent;

import java.time.Instant;

/**
 * What a person is asked before a press that can't be undone: the page, the button and its row, word for word from the
 * element the guard will compare. One card allows at most one press.
 */
public record Card(String id, String page, String button, String row, Instant expiresAt) { }
