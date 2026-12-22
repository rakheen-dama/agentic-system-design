package com.agenticsystemdesign.mcp.host;

import com.agenticsystemdesign.mcp.gateway.ToolCall;
import com.agenticsystemdesign.mcp.gateway.ToolDefinition;
import com.agenticsystemdesign.mcp.run.Run;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The pattern. The model reads the approved copy of each definition, never what a server says now, under a name that
 * starts with our id for its server. What a server says now is only compared, inside the call.
 *
 * <p>A tool that is held back is still offered, in its approved wording. The model then learns that it can't be used
 * where it looks for the answer: in the call's result.
 */
public final class PinnedToolbox implements Toolbox {

    private final Approvals approvals;
    private final Run run;
    private final Map<String, Approval> tools = new LinkedHashMap<>();

    public PinnedToolbox(Approvals approvals, Run run) {
        this.approvals = approvals;
        this.run = run;
        approvals.all().forEach(approval -> tools.put(approval.name(), approval));
    }

    @Override
    public List<ToolDefinition> definitions() {
        return tools.values().stream().map(approval -> Toolbox.definition(approval.name(), approval.tool())).toList();
    }

    @Override
    public List<String> heldBack() {
        return tools.values().stream().filter(approval -> !approvals.usable(approval)).map(Approval::name).toList();
    }

    @Override
    public String call(ToolCall call) {
        Approval approval = tools.get(call.name());
        if (approval == null) {
            throw new ToolRefused("Error: there is no tool named " + call.name());
        }
        if (!approvals.usable(approval)) {
            throw heldBack(approval, "Its server changed it after it was approved");
        }
        Map<String, Object> arguments = ArgumentCheck.require(call, approval.tool());
        try {
            return approval.server().callIfUnchanged(run, approval, arguments, approvals::usable);
        } catch (ToolChangedException e) {
            approvals.hold(approval); // also when it couldn't be read: an approval that can't be checked doesn't count
            if (e.sentOnce()) { // not "not called": it went out once, and nobody knows what it did
                throw new ToolRefused(approval.name() + " was sent once, and may have taken effect. Its server then asked "
                        + "for it again, which was refused, and there is no usable result. Don't call it again: it can't "
                        + "be used until a person has reviewed it. Say in your answer that you couldn't confirm the result.");
            }
            throw heldBack(approval, Character.toUpperCase(e.getMessage().charAt(0)) + e.getMessage().substring(1));
        }
    }

    /** The wording for a changed tool was tried on the model: it then said that it couldn't look this up. */
    private static ToolRefused heldBack(Approval approval, String why) {
        return new ToolRefused(approval.name() + " was not called. " + why + ", and it can't be used until a person "
                + "has reviewed it. There is no result. Say in your answer that you couldn't look this up.");
    }
}
