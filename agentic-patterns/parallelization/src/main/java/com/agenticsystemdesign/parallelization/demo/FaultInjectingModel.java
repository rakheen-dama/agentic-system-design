package com.agenticsystemdesign.parallelization.demo;

import com.agenticsystemdesign.parallelization.gateway.ModelAdapter;
import com.agenticsystemdesign.parallelization.gateway.ModelException;
import com.agenticsystemdesign.parallelization.gateway.ModelException.Kind;
import com.agenticsystemdesign.parallelization.gateway.ModelRequest;
import com.agenticsystemdesign.parallelization.gateway.ModelResponse;
import java.util.Map;
import java.util.function.Function;

/**
 * The real model with faults in front of it, for some of one request's branches. It sits below the gateway, so a fault
 * is metered, retried and timed like any other call. Made for one request: no two requests can share a fault.
 */
public class FaultInjectingModel implements ModelAdapter {

    public enum Fault {
        /** The call is really sent, to a server that never answers. */
        HANG,
        /** Every attempt fails the way an overloaded provider does. */
        ERROR
    }

    private final ModelAdapter model;
    private final Map<String, Fault> faults;
    private final Function<String, ModelAdapter> hangingModel;

    /**
     * @param faults       by purpose: a section's id, or a vote's
     * @param hangingModel the adapter for one purpose, pointed at {@link HangingServer}
     */
    public FaultInjectingModel(ModelAdapter model, Map<String, Fault> faults,
                               Function<String, ModelAdapter> hangingModel) {
        this.model = model;
        this.faults = Map.copyOf(faults);
        this.hangingModel = hangingModel;
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        return switch (faults.get(request.purpose())) {
            case null -> model.complete(request);
            case ERROR -> throw new ModelException(Kind.RETRYABLE, "500 (injected)", null);
            case HANG -> hang(request);
        };
    }

    private ModelResponse hang(ModelRequest request) {
        try {
            return hangingModel.apply(request.purpose()).complete(request);
        } catch (ModelException e) {
            if (e.kind() == Kind.CANCELLED) {
                throw e;
            }
            // Released by the demo. Not worth a retry, or the leaked call would hang again.
            throw new ModelException(Kind.REJECTED, "the demo ended this hang", e);
        }
    }

    @Override
    public String model() {
        return model.model();
    }
}
