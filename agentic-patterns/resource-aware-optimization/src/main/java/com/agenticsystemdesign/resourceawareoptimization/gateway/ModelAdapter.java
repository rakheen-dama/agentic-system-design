package com.agenticsystemdesign.resourceawareoptimization.gateway;

/**
 * One provider behind the gateway. An adapter only translates: limits, retries, prices and the trace live in
 * {@link ModelGateway}, once for every provider.
 */
public interface ModelAdapter {

    String model();

    /** The request's input tokens, erring high. An adapter whose model counts differently overrides it. */
    default int estimateInput(ModelRequest request) {
        return TokenEstimator.estimate(request);
    }

    /** What the gateway's price stands for, for the log and the trace: "shadow", or "billed" if somebody sends a bill. */
    default String dollars() {
        return "shadow";
    }

    /** @throws ModelException when no usable reply came back */
    ModelResponse complete(ModelRequest request);
}
