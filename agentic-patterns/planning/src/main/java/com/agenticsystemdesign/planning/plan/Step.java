package com.agenticsystemdesign.planning.plan;

import java.util.List;
import java.util.regex.Pattern;

/**
 * One step of a plan, as the model (or whoever supplied the plan) wrote it. Nothing here is checked yet.
 *
 * @param after  the ids of the steps that must be finished before this one
 * @param expect the outcome the rest of the plan counts on
 */
public record Step(String id, String tool, String batch, List<String> after, String expect) {

    /**
     * What a step id is: s and a number of at most nine digits. The validator refuses any other, and the desk counts
     * new ids from these, so both go by this one pattern. Ids near s999999999 leave no room for a new plan's ids: that
     * job ends with a person.
     */
    public static final Pattern ID = Pattern.compile("s(\\d{1,9})");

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
