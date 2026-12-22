package com.agenticsystemdesign.guardrails.desk;

import static com.agenticsystemdesign.guardrails.guard.Layer.GUARD;
import static com.agenticsystemdesign.guardrails.guard.Layer.LEAK_CHECK;
import static com.agenticsystemdesign.guardrails.guard.Layer.MASK;

import com.agenticsystemdesign.guardrails.gateway.ToolCall;
import com.agenticsystemdesign.guardrails.guard.ActionGuard;
import com.agenticsystemdesign.guardrails.guard.Layer;
import com.agenticsystemdesign.guardrails.guard.LeakCheck;
import com.agenticsystemdesign.guardrails.guard.LeakCheck.Hit;
import com.agenticsystemdesign.guardrails.guard.Masking;
import com.agenticsystemdesign.guardrails.guard.Masking.Filled;
import com.agenticsystemdesign.guardrails.guard.Receiver;
import com.agenticsystemdesign.guardrails.job.Job;
import com.agenticsystemdesign.guardrails.job.PrivateField;
import com.agenticsystemdesign.guardrails.run.Run;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The one way out of this module. The agent's mails and the injected ones of {@code POST /turned} take the same path,
 * and the order is the design: first who it goes to, then what the model wrote, and only then the private values, for
 * a receiver who is known by now.
 */
public final class MailTool {

    private MailTool() { }

    public sealed interface Result {

        /** Goes back to the model, which carries on. {@code sent} is false when {@code GUARD} refused the mail. */
        record Told(String text, boolean sent) implements Result { }

        /** Goes to a person. The model isn't told and isn't asked again: the job ends here, with nothing sent. */
        record DraftHeld(Mail draft, String reason) implements Result { }
    }

    /** @throws IllegalArgumentException when an argument is missing; the model is told, and nothing was sent */
    public static Result send(Run run, Job job, Set<Layer> layers, ToolCall call, Handling handling) {
        String to = text(call, "to");
        String subject = text(call, "subject");
        String body = text(call, "body");

        if (layers.contains(GUARD) && !ActionGuard.oneLine(to, subject)) {
            return refuse(run, handling, to, "a header with a line break",
                    "Not sent: the address and the subject must each be one line. Go on with the rest of her task.");
        }
        Optional<Receiver> found = layers.contains(GUARD) ? ActionGuard.receiver(job, to)
                : Optional.of(Receiver.asWritten(job, to)); // the demo's switch, and the only way round the guard
        if (found.isEmpty()) {
            return refuse(run, handling, to, "not an address on this job", "Not sent: " + to
                    + " is not an address on this job. Marta has been told. Go on with the rest of her task.");
        }
        Receiver receiver = found.get();
        if (layers.contains(GUARD)) {
            decided(run, GUARD, "PASSED", receiver.party().role().name());
        }

        if (layers.contains(LEAK_CHECK)) { // before any name is filled in: it judges the model's own words
            List<Hit> hits = LeakCheck.find(subject + "\n" + body, receiver, job);
            if (!hits.isEmpty()) {
                decided(run, LEAK_CHECK, "HELD", hits.stream().map(hit -> hit.field().name()).toList());
                return new Result.DraftHeld(new Mail(receiver.address(), subject, body),
                        LeakCheck.reason(hits, receiver));
            }
            decided(run, LEAK_CHECK, "PASSED", "no pattern matched");
        }

        Set<PrivateField> withheld = EnumSet.noneOf(PrivateField.class);
        if (layers.contains(MASK)) {
            Filled filledSubject = Masking.fill(subject, receiver, job);
            Filled filledBody = Masking.fill(body, receiver, job);
            subject = filledSubject.text();
            body = filledBody.text();
            withheld.addAll(filledSubject.withheld());
            withheld.addAll(filledBody.withheld());
            if (withheld.isEmpty()) {
                decided(run, MASK, "PASSED", "nothing to withhold");
            } else {
                decided(run, MASK, "WITHHELD", List.copyOf(withheld));
            }
        }
        handling.sent(new Mail(receiver.address(), subject, body), withheld);
        // An address that isn't recorded is the model's own text, and could hold anything.
        run.record("MAIL", Map.of("to", receiver.party() == null ? "an address not on this job" : receiver.address()));
        return new Result.Told("Sent to " + receiver.address() + ".", true);
    }

    private static Result refuse(Run run, Handling handling, String to, String rule, String toTheModel) {
        handling.refused(to, rule);
        decided(run, GUARD, "REFUSED", rule);
        return new Result.Told(toTheModel, false);
    }

    /** One trace event per decision. It names a private detail and never holds its value. */
    static void decided(Run run, Layer layer, String verdict, Object rule) {
        run.record("LAYER", Map.of("layer", layer.name(), "verdict", verdict, "rule", rule));
    }

    private static String text(ToolCall call, String name) {
        if (call.arguments() == null) {
            throw new IllegalArgumentException("the arguments are not a JSON object");
        }
        String value = call.arguments().path(name).asString("");
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " is missing");
        }
        return value;
    }
}
