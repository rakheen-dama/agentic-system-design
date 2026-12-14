package com.agenticsystemdesign.incidentinvestigationagent.tools;

import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.EvidenceStore;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolArguments.Args;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome.Status;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Runs one read tool call in order: the gate (deny by default for the author's kind), the arguments (checked
 * against the schema the model was shown), the read and the shaping, then the result saved as evidence <i>before</i>
 * the model sees it, once per call (a retried activity gets the first attempt's row). The content quotes the
 * evidence id ({@code "ev-7" search_logs ...}), so every later citation names something the harness wrote.
 */
@Component
public class GatedToolRunner implements ToolRunner {

    private final ReadToolCatalog catalog;
    private final ReadTools tools;
    private final EvidenceStore evidence;

    GatedToolRunner(ReadToolCatalog catalog, ReadTools tools, EvidenceStore evidence) {
        this.catalog = catalog;
        this.tools = tools;
        this.evidence = evidence;
    }

    @Override
    public ToolOutcome run(ToolContext ctx, ToolCall call) {
        if (!ToolGate.allows(ctx.authorKind(), call.name())) {
            return outcome(call, Status.REFUSED, ToolGate.refusal(ctx.authorKind(), call.name()), null);
        }
        try {
            Args args = ToolArguments.check(call.name(), catalog.definition(call.name()).orElseThrow().parameters(),
                    call.arguments());
            if (call.name().equals("get_evidence")) {
                return earlier(ctx, call, args.text("evidence_id"));
            }
            ToolResult result = tools.run(ctx, call.name(), args);
            Evidence saved = tools.save(ctx, ctx.author(), call.name(), result, ctx.author() + "/" + call.id());
            return outcome(call, saved.unavailable() ? Status.UNAVAILABLE : Status.OK,
                    "\"" + saved.ref() + "\" " + saved.body(), saved.seq());
        } catch (InvalidToolCall e) {
            return outcome(call, Status.INVALID, e.getMessage(), null);
        }
    }

    /**
     * An earlier result, exactly as the model first saw it, of this investigation only: ids are numbered per
     * investigation, so another's don't exist here.
     */
    private ToolOutcome earlier(ToolContext ctx, ToolCall call, String ref) {
        Evidence e = evidence.get(ctx.investigationId(), Evidence.parseRef(ref))
                .orElseThrow(() -> new InvalidToolCall(("'%s' is not evidence of this investigation: cite ids like "
                        + "\"ev-3\" from its results").formatted(ResultShaper.safe(ref))));
        return outcome(call, Status.OK, "\"" + e.ref() + "\" " + e.body(), null);
    }

    private static ToolOutcome outcome(ToolCall call, Status status, String content, Integer evidenceSeq) {
        return new ToolOutcome(call.id(), call.name(), status, content,
                evidenceSeq == null ? List.of() : List.of(evidenceSeq));
    }
}
