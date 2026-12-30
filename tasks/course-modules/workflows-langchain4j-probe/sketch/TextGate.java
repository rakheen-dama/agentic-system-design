package com.agenticsystemdesign.workflows;

import java.util.Map;

/** For an agent that writes a text: there has to be one. Half a text was already stopped by {@link Gate}. */
public final class TextGate extends Gate<String> {

    @Override
    protected Verdict<String> read(String reply, Map<String, Object> inputs) {
        return reply.isBlank() ? new Verdict.Repair<>("The reply is empty.") : new Verdict.Pass<>(reply);
    }
}
