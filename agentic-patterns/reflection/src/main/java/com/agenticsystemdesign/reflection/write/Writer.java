package com.agenticsystemdesign.reflection.write;

import com.agenticsystemdesign.reflection.brief.Brief;
import com.agenticsystemdesign.reflection.brief.Fact;
import com.agenticsystemdesign.reflection.gateway.Message;
import com.agenticsystemdesign.reflection.gateway.ModelGateway;
import com.agenticsystemdesign.reflection.gateway.ModelRequest;
import com.agenticsystemdesign.reflection.run.Run;
import java.util.List;
import org.springframework.stereotype.Component;

/** Writes the first draft. The only step of the loop that reads the request, with everything it pushes for. */
@Component
public class Writer {

    private static final String SYSTEM = """
            You write passenger notices for Harbourline, a ferry company. The facts decide what is true; the request only says
            what the requester would like. Reply with the notice text only, in plain sentences.
            """;

    private final ModelGateway models;

    public Writer(ModelGateway models) {
        this.models = models;
    }

    public String write(Run run, Brief brief) {
        return models.complete(run, request("writer", conversation(brief))).content();
    }

    /** The messages that ask for the first draft. */
    public static List<Message> conversation(Brief brief) {
        return List.of(Message.system(SYSTEM + Rules.of(brief.facts())),
                Message.user(Fact.lines(brief.facts()) + "\n\nRequest: " + brief.request()));
    }

    /** How every notice text is asked for, whoever asks: plain text, with some freedom in the wording. */
    public static ModelRequest request(String purpose, List<Message> messages) {
        return new ModelRequest(purpose, messages, null, 400, false, null, 0.7);
    }
}
