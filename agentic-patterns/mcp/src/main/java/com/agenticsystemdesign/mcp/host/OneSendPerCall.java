package com.agenticsystemdesign.mcp.host;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCMessage;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.client.transport.McpClientTransport;
import io.modelcontextprotocol.modern.client.transport.McpTransportRequest;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import reactor.core.publisher.Flux;

/**
 * Below the SDK: one {@code tools/call} per call of ours. The SDK sends a call again by itself after some answers (a
 * header mismatch, a protocol version to renegotiate), with a definition it fetched itself and without our comparison.
 * Every call of ours carries its own id in {@code _meta}, which the SDK copies into each send, so a second send with the
 * same id, or a call without one, never leaves this machine.
 */
final class OneSendPerCall implements McpClientTransport {

    static final String KEY = "com.agenticsystemdesign/call";
    private static final TypeRef<Map<String, Object>> MAP = new TypeRef<>() { };

    /** The SDK tried to send one of our calls a second time. */
    static final class SentAgain extends RuntimeException {
        SentAgain() {
            super("a second send of one call was refused");
        }
    }

    private final McpClientTransport transport;
    private final Set<Object> sent = ConcurrentHashMap.newKeySet();

    OneSendPerCall(McpClientTransport transport) {
        this.transport = transport;
    }

    @Override
    public Flux<JSONRPCMessage> exchange(McpTransportRequest request) {
        if (McpSchema.METHOD_TOOLS_CALL.equals(request.method())) {
            Map<String, Object> params = McpJsonDefaults.getMapper().convertValue(request.message().params(), MAP);
            Object call = params.get("_meta") instanceof Map<?, ?> meta ? meta.get(KEY) : null;
            if (call == null || !sent.add(call)) {
                return Flux.error(new SentAgain());
            }
        }
        return transport.exchange(request);
    }

    /** The call is over: its id can't come back. */
    void done(String call) {
        sent.remove(call);
    }

    @Override
    public boolean mirrorsToolParams() {
        return transport.mirrorsToolParams(); // or the SDK stops sending the headers a server asks for
    }
}
