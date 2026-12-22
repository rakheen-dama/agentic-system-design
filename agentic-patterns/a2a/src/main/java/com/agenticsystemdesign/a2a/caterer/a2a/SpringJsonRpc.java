package com.agenticsystemdesign.a2a.caterer.a2a;

import org.a2aproject.sdk.server.TransportMetadata;
import org.a2aproject.sdk.spec.TransportProtocol;

/** Tells the SDK that this app serves JSON-RPC. It looks with ServiceLoader, and only its Quarkus artifact says so. */
public class SpringJsonRpc implements TransportMetadata {
    @Override
    public String getTransportProtocol() {
        return TransportProtocol.JSONRPC.asString();
    }
}
