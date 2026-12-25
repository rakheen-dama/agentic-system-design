package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.check.FactSheet;
import com.agenticsystemdesign.promptchaining.check.TextKind;
import com.agenticsystemdesign.promptchaining.check.UncheckedAnswer;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.exhibit.MakersFile;
import com.agenticsystemdesign.promptchaining.gateway.ModelGateway;
import com.agenticsystemdesign.promptchaining.gateway.ModelRequest;
import com.agenticsystemdesign.promptchaining.run.Run;
import java.util.Map;
import org.springframework.stereotype.Component;

/** The same four steps with nothing between them, for comparison: each step believes the one before it. */
@Component
public class UngatedChain {

    private final ModelGateway models;
    private final MakersFile makers;

    public UngatedChain(ModelGateway models, MakersFile makers) {
        this.models = models;
        this.makers = makers;
    }

    public UncheckedAnswer run(Run run, Exhibit exhibit) {
        String factsReply = ask(run, FactsPrompt.request(exhibit, makers));
        FactSheet facts = FactSheet.read(factsReply);

        String label = ask(run, TextPrompt.request(TextKind.LABEL, exhibit, facts, null));
        String audio = ask(run, TextPrompt.request(TextKind.AUDIO, exhibit, facts, label));
        String children = ask(run, TextPrompt.request(TextKind.CHILDREN, exhibit, facts, audio));

        return new UncheckedAnswer(factsReply,
                Map.of(TextKind.LABEL, label, TextKind.AUDIO, audio, TextKind.CHILDREN, children));
    }

    private String ask(Run run, ModelRequest request) {
        return models.complete(run, request).content();
    }
}
