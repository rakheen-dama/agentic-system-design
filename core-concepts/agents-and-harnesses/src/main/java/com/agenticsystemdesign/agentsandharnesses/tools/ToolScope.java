package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.task.Audience;
import java.util.ArrayList;
import java.util.List;

/**
 * Which tools a task gets, decided once, in code, when the task is created: never by the model, and never by the
 * issue text. Deny by default: a tool is in scope only if a rule below puts it there.
 * <ul>
 *   <li>Everyone gets the read-only investigation tools and finish_task.</li>
 *   <li>Changing code (edit_file, publish_fix) needs a requester who is a maintainer.</li>
 *   <li>Production logs hold customer data. They are in scope only when the answer stays private: the requester's
 *       right to read them doesn't extend to everyone who can read a public issue.</li>
 * </ul>
 * The scope is fixed for the run, which also keeps the tool definitions (the prompt's prefix) stable.
 */
public final class ToolScope {

    public static final List<String> INVESTIGATE = List.of("search_code", "read_file", "run_tests", "read_artifact",
            "note_finding", "investigate", "finish_task");
    public static final List<String> CHANGE = List.of("edit_file", "publish_fix");
    public static final List<String> PRIVATE_DATA = List.of("read_prod_logs");

    private ToolScope() { }

    public record Decision(List<String> tools, List<String> reasons) { }

    public static Decision forTask(String requester, Audience audience, List<String> maintainers) {
        List<String> tools = new ArrayList<>(INVESTIGATE);
        List<String> reasons = new ArrayList<>();
        boolean maintainer = maintainers.contains(requester);
        if (maintainer) {
            tools.addAll(CHANGE);
            reasons.add(requester + " is a maintainer: may edit and publish");
        } else {
            reasons.add(requester + " is not a maintainer: read-only (no edit_file, no publish_fix)");
        }
        if (maintainer && audience == Audience.PRIVATE) {
            tools.addAll(PRIVATE_DATA);
            reasons.add("private issue: read_prod_logs allowed");
        } else if (audience == Audience.PUBLIC) {
            reasons.add("public issue: the answer is visible to anyone, so read_prod_logs is off");
        }
        return new Decision(List.copyOf(tools), List.copyOf(reasons));
    }
}
