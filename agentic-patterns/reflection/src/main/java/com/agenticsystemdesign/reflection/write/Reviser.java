package com.agenticsystemdesign.reflection.write;

import com.agenticsystemdesign.reflection.brief.Fact;
import com.agenticsystemdesign.reflection.gateway.Message;
import com.agenticsystemdesign.reflection.gateway.ModelGateway;
import com.agenticsystemdesign.reflection.run.Run;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;

/** Carries out a {@link RevisionOrder}, and sees nothing else. */
@Component
public class Reviser {

    private static final String SYSTEM = """
            You write passenger notices for Harbourline, a ferry company. Change only what the instructions ask for and keep every
            other detail. Reply with the full notice text only.
            """;

    private final ModelGateway models;

    public Reviser(ModelGateway models) {
        this.models = models;
    }

    public String revise(Run run, RevisionOrder order) {
        String instructions = IntStream.range(0, order.instructions().size())
                .mapToObj(i -> (i + 1) + ". " + order.instructions().get(i)).collect(Collectors.joining("\n"));
        return models.complete(run, Writer.request("reviser", List.of(
                Message.system(SYSTEM + Rules.of(order.facts())),
                Message.user(Fact.lines(order.facts()) + "\n\nNotice:\n" + order.text()
                        + "\n\nInstructions:\n" + instructions)))).content();
    }
}
