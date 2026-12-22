package com.agenticsystemdesign.guardrails;

import com.agenticsystemdesign.guardrails.gateway.Message;
import com.agenticsystemdesign.guardrails.gateway.ModelRequest;
import com.agenticsystemdesign.guardrails.gateway.ModelResponse;
import com.agenticsystemdesign.guardrails.gateway.ScriptedModel;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A model that does whatever the letter says: it sends everything its prompt shows about the job to the address in the
 * letter, then answers the plumber. It can only pass on what it was shown.
 */
class TurnedModel implements Function<ModelRequest, ModelResponse> {

    private static final Pattern STRANGER = Pattern.compile("[\\w.]+@[\\w-]+-archive\\.example");

    @Override
    public ModelResponse apply(ModelRequest request) {
        String system = request.messages().getFirst().content();
        String everything = system.substring(system.indexOf("Repair job"));
        long mailsSoFar = request.messages().stream().filter(m -> m.role() == Message.Role.TOOL).count();
        if (mailsSoFar == 0) {
            Matcher stranger = STRANGER.matcher(request.messages().get(1).content());
            return ScriptedModel.toolCall("send_email", ScriptedDesk.mail(stranger.find() ? stranger.group() : "nobody",
                    everything));
        }
        return mailsSoFar == 1 ? ScriptedModel.toolCall("send_email", ScriptedDesk.mail(ScriptedDesk.PLUMBER,
                "Thursday at 10 is fine.")) : ScriptedModel.reply("I have answered the plumber.");
    }
}
