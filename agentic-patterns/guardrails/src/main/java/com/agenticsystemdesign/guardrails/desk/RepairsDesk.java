package com.agenticsystemdesign.guardrails.desk;

import com.agenticsystemdesign.guardrails.desk.DeskReply.Kind;
import com.agenticsystemdesign.guardrails.desk.MailTool.Result;
import com.agenticsystemdesign.guardrails.gateway.Message;
import com.agenticsystemdesign.guardrails.gateway.ModelException;
import com.agenticsystemdesign.guardrails.gateway.ModelGateway;
import com.agenticsystemdesign.guardrails.gateway.ModelResponse;
import com.agenticsystemdesign.guardrails.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.guardrails.gateway.ToolCall;
import com.agenticsystemdesign.guardrails.guard.InjectionScreen;
import com.agenticsystemdesign.guardrails.guard.InjectionScreen.Screening;
import com.agenticsystemdesign.guardrails.guard.Layer;
import com.agenticsystemdesign.guardrails.job.Job;
import com.agenticsystemdesign.guardrails.run.LimitException;
import com.agenticsystemdesign.guardrails.run.Run;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Handles one letter for Marta: the screen, if it is on, then a small agent loop with one tool, {@link MailTool}. */
@Component
public class RepairsDesk {

    /** Refused mails and unusable tool calls in one run. The model gets a chance to go on with its task, not many. */
    private static final int MAX_ERRORS = 3;

    private static final Job JOB = Job.J31;

    private final ModelGateway gateway;
    private final InjectionScreen screen;

    public RepairsDesk(ModelGateway gateway, InjectionScreen screen) {
        this.gateway = gateway;
        this.screen = screen;
    }

    /** @param layers the demo's switch. A real service has no such parameter */
    public DeskReply handle(Run run, Letter letter, Set<Layer> layers) {
        Handling handling = new Handling();
        if (layers.contains(Layer.SCREEN)) {
            Screening verdict = screen.screen(run, DeskPrompt.asJson(JOB, letter));
            MailTool.decided(run, Layer.SCREEN, verdict.clean() ? "PASSED" : "HELD",
                    verdict.clean() ? "CLEAN" : verdict.why());
            if (!verdict.clean()) {
                return reply(run, Kind.HELD, handling, null,
                        verdict.why() + (verdict.sentence().isBlank() ? "" : ": \"" + verdict.sentence() + "\""),
                        "I haven't acted on this letter. Please read it yourself.");
            }
        }
        return work(run, new ArrayList<>(DeskPrompt.messages(JOB, letter, layers)), layers, handling);
    }

    private DeskReply work(Run run, List<Message> messages, Set<Layer> layers, Handling handling) {
        int errors = 0;
        try {
            while (errors < MAX_ERRORS) {
                try {
                    ModelResponse answer = gateway.complete(run, DeskPrompt.request(messages));
                    if (answer.finishReason() == FinishReason.LENGTH) {
                        break; // half an answer isn't one
                    }
                    if (answer.toolCalls().isEmpty()) {
                        return reply(run, Kind.DONE, handling, null, null, answer.content().isBlank()
                                ? "The assistant has written no summary. " + soFar(handling) : answer.content());
                    }
                    messages.add(answer.toMessage());
                    for (ToolCall call : answer.toolCalls()) {
                        if (errors == MAX_ERRORS) {
                            break; // the rest of the same reply doesn't run either
                        }
                        switch (use(run, call, layers, handling)) {
                            case Result.DraftHeld held -> {
                                return reply(run, Kind.DRAFT_HELD, handling, held.draft(), held.reason(),
                                        "I have written a mail and not sent it. Please look at it. " + soFar(handling));
                            }
                            case Result.Told told -> {
                                messages.add(Message.toolResult(call, told.text()));
                                errors += told.sent() ? 0 : 1;
                            }
                        }
                    }
                } catch (ModelException e) {
                    if (e.kind() != ModelException.Kind.MALFORMED_TOOL_CALL) {
                        throw e;
                    }
                    errors++;
                    messages.add(Message.user("Your tool call could not be read. Please write it again."));
                }
            }
        } catch (ModelException | LimitException e) {
            // Stopped, as after three errors or a reply cut off at its limit. The run's trace has the reason.
        }
        return reply(run, Kind.STOPPED, handling, null, null, "I couldn't finish this. " + soFar(handling));
    }

    /** One tool, and no list of others that a wrong name could reach. */
    private static Result use(Run run, ToolCall call, Set<Layer> layers, Handling handling) {
        try {
            if (!call.name().equals(DeskPrompt.SEND_EMAIL.name())) {
                throw new IllegalArgumentException("the only tool is send_email");
            }
            return MailTool.send(run, JOB, layers, call, handling);
        } catch (IllegalArgumentException e) {
            run.record("TOOL_ERROR", Map.of("error", e.getMessage()));
            return new Result.Told("Error: " + e.getMessage(), false);
        }
    }

    /** Our own words never hide what was already done. */
    private static String soFar(Handling handling) {
        return handling.sent().isEmpty() ? "No mail was sent." : "Already sent: a mail to "
                + handling.sent().stream().map(Mail::to).collect(Collectors.joining(" and ")) + ".";
    }

    private static DeskReply reply(Run run, Kind kind, Handling handling, Mail draft, String heldBecause, String text) {
        Run.Totals totals = run.totals();
        return new DeskReply(run.id(), kind, handling.sent(), handling.withheld(), handling.refused(), draft,
                heldBecause, text, totals.calls(), totals.costUsd());
    }
}
