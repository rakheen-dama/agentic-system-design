package com.agenticsystemdesign.incidentinvestigationagent.gateway;

/**
 * What the gateway tells an adapter besides the request: who calls (the scripted model answers per role and
 * author) and how the role's profile says to run it.
 *
 * @param think         whether the model may reason first (the request's choice, else the role's)
 * @param effort        Anthropic's effort for this role (low | medium | high), or null
 * @param contextWindow the role's window (Ollama's num_ctx)
 */
public record CallOptions(Role role, String author, boolean think, String effort, int contextWindow) { }
