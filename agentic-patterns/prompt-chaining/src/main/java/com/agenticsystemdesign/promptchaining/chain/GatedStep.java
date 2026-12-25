package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.check.Outcome;
import com.agenticsystemdesign.promptchaining.check.Outcome.NoAnswer;
import com.agenticsystemdesign.promptchaining.check.Outcome.Passed;
import com.agenticsystemdesign.promptchaining.check.Outcome.Refused;
import com.agenticsystemdesign.promptchaining.gateway.Message;
import com.agenticsystemdesign.promptchaining.gateway.ModelGateway;
import com.agenticsystemdesign.promptchaining.gateway.ModelRequest;
import com.agenticsystemdesign.promptchaining.gateway.ModelResponse;
import com.agenticsystemdesign.promptchaining.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.promptchaining.run.Run;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/** One step of the chain: ask the model, let the gate judge, repair at most once. Only a checked value gets out. */
@Component
class GatedStep {

    private static final int MAX_ATTEMPTS = 2;

    private final ModelGateway models;

    GatedStep(ModelGateway models) {
        this.models = models;
    }

    /**
     * @param gate         turns the model's reply into a checked value, or says why not
     * @param repairPrompt the message that sends the gate's reasons back to the model
     * @throws ChainStopped when the repair is refused too, or when the model says that it doesn't know
     */
    <T> T run(Run run, ChainRecord record, ModelRequest request, Function<String, Outcome<T>> gate,
              Function<List<String>, String> repairPrompt) {
        String step = request.purpose();
        record.begin(step);

        // Paid for in an earlier pass, for this very request? It still has to get past today's gate.
        Optional<String> kept = record.keptReply(step, request);
        if (kept.isPresent() && gate.apply(kept.get()) instanceof Passed<T>(T value)) {
            record.reused(step);
            return value;
        }

        ModelRequest ask = request;
        for (int attempt = 1; ; attempt++) {
            ModelResponse reply = models.complete(run, ask);
            Outcome<T> outcome = reply.finishReason() == FinishReason.LENGTH
                    ? new Refused<>(List.of("it stops in the middle"))
                    : gate.apply(reply.content());
            record.attempt(step, request, reply.content(), outcome);

            switch (outcome) {
                case Passed<T>(T value) -> {
                    return value;
                }
                case NoAnswer<T>(String why) -> throw new ChainStopped(List.of(why));
                case Refused<T>(List<String> problems) -> {
                    if (attempt == MAX_ATTEMPTS) {
                        throw new ChainStopped(problems);
                    }
                    ask = repair(request, reply.content(), repairPrompt.apply(problems));
                }
            }
        }
    }

    /** The same conversation, with the refused reply and the reasons added. */
    private static ModelRequest repair(ModelRequest request, String refusedReply, String reasons) {
        List<Message> messages = new ArrayList<>(request.messages());
        messages.add(Message.assistant(refusedReply));
        messages.add(Message.user(reasons));
        return new ModelRequest(request.purpose(), messages, request.tools(), request.maxOutputTokens(),
                request.think(), request.responseSchema(), request.temperature());
    }
}
