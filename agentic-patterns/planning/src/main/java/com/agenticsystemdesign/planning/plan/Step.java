package com.agenticsystemdesign.planning.plan;

import java.util.List;

/**
 * One step of a plan, as the model (or whoever supplied the plan) wrote it. Nothing here is checked yet.
 *
 * @param after  the ids of the steps that must be finished before this one
 * @param expect the outcome the rest of the plan counts on
 */
public record Step(String id, String tool, String batch, List<String> after, String expect) {

    public Step { // a missing field is empty, and never a crash: the validator's rules look at it
        id = id == null ? "" : id;
        tool = tool == null ? "" : tool;
        batch = batch == null ? "" : batch;
        after = after == null ? List.of() : after.stream().map(String::valueOf).toList();
        expect = expect == null ? "" : expect;
    }

    /** "s3 trace_shipments B-12" */
    public String label() {
        return id + " " + tool + " " + batch;
    }
}
