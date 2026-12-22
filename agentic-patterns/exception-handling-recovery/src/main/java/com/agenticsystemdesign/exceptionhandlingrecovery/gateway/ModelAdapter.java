package com.agenticsystemdesign.exceptionhandlingrecovery.gateway;

/**
 * One provider behind the gateway. An adapter only translates: limits, retries, prices and the trace live in
 * {@link ModelGateway}, once for every provider.
 */
public interface ModelAdapter {

    String model();

    /** @throws ModelException when no usable reply came back */
    ModelResponse complete(ModelRequest request);
}
