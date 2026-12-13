package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.Locale;
import java.util.Optional;

/**
 * Every tool the harness knows. There is no publish tool: after {@link #FINISH_TASK} the harness itself snapshots,
 * verifies, proposes and (once a maintainer approves) publishes, to a destination taken from policy.
 */
public enum ToolName {
    LIST_FILES(true),
    READ_FILE(true),
    SEARCH_CODE(true),
    /** Runs the workspace's tests in the sandbox. Changes nothing the next materialisation sees. */
    RUN_TESTS(true),
    EDIT_FILE(false),
    READ_ARTIFACT(true),
    /** Sensitive data: never in the scope of a run on a public issue. */
    READ_PROD_LOGS(true),
    /** Starts the read-only subagent (a child workflow). Arguments: {@code {"question": "..."}}. */
    INVESTIGATE(true),
    /**
     * Ends the agent loop. Arguments: {@code {"summary": "..."}}. Handled by the workflow, never scheduled as an
     * activity.
     */
    FINISH_TASK(true);

    private final boolean readOnly;

    ToolName(boolean readOnly) {
        this.readOnly = readOnly;
    }

    /** Read-only tools in one turn may run as parallel activities. */
    public boolean readOnly() {
        return readOnly;
    }

    /** The name the model sees and calls: {@code read_file}. */
    public String wireName() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** The tool a model's call names, or empty for a name the harness doesn't know. */
    public static Optional<ToolName> fromWire(String name) {
        for (ToolName tool : values()) {
            if (tool.wireName().equals(name)) {
                return Optional.of(tool);
            }
        }
        return Optional.empty();
    }
}
