package com.agenticsystemdesign.promptchaining.chain;

import java.util.List;

/** A gate has said its last word: no later step runs, and a person has to look. */
public class ChainStopped extends RuntimeException {

    private final List<String> reasons;

    ChainStopped(List<String> reasons) {
        super(String.join("; ", reasons));
        this.reasons = List.copyOf(reasons);
    }

    public List<String> reasons() {
        return reasons;
    }
}
