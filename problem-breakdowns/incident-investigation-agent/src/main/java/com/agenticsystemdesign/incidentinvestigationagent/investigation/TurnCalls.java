package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Async;
import io.temporal.workflow.CancellationScope;
import io.temporal.workflow.Promise;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Runs the tool calls of one model turn, in workflow code. The read calls run in parallel, each its own activity
 * through the gated runner; then the author's control calls run in order, the ones that end a loop ({@code conclude},
 * {@code report_lead}, {@code give_verdict}) last, so they see this turn's evidence. The results come back in the
 * order the model asked, one per call, as the provider expects.
 */
public final class TurnCalls {

    private static final Set<String> ENDING = Set.of(ControlTools.CONCLUDE, ControlTools.REPORT_LEAD,
            ControlTools.GIVE_VERDICT);

    private TurnCalls() { }

    public static List<ToolOutcome> run(List<ToolCall> calls, ToolContext ctx, InvestigationActivities tools,
                                        Function<ToolCall, ToolOutcome> control) {
        List<Promise<ToolOutcome>> reads = new ArrayList<>();
        for (ToolCall call : calls) {
            reads.add(ControlTools.handles(ctx.authorKind(), call.name()) ? null
                    : Async.function(tools::runTool, ctx, call));
        }
        ToolOutcome[] done = new ToolOutcome[calls.size()];
        List<Integer> controls = new ArrayList<>();
        for (int i = 0; i < calls.size(); i++) {
            if (reads.get(i) != null) {
                done[i] = outcome(calls.get(i), reads.get(i));
            } else {
                controls.add(i);
            }
        }
        controls.sort(Comparator.comparing(i -> ENDING.contains(calls.get(i).name())));
        for (int i : controls) {
            done[i] = control.apply(calls.get(i));
        }
        return List.of(done);
    }

    /** How many of a turn's calls the model must repair, INVALID or REFUSED (they count toward the repair limit). */
    public static int invalid(List<ToolOutcome> outcomes) {
        return (int) outcomes.stream().filter(o -> o.status() == ToolOutcome.Status.INVALID
                || o.status() == ToolOutcome.Status.REFUSED).count();
    }

    private static ToolOutcome outcome(ToolCall call, Promise<ToolOutcome> read) {
        try {
            return read.get();
        } catch (ActivityFailure e) {
            if (CancellationScope.current().isCancelRequested()) {
                throw e;
            }
            return new ToolOutcome(call.id(), call.name(), ToolOutcome.Status.ERROR,
                    "The tool failed after retries; try another source or a narrower query.", List.of());
        }
    }
}
