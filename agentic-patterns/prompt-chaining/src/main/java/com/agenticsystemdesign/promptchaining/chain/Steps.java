package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.check.CheckedFacts;
import com.agenticsystemdesign.promptchaining.check.CheckedText;
import com.agenticsystemdesign.promptchaining.check.TextKind;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.exhibit.MakersFile;
import com.agenticsystemdesign.promptchaining.run.Run;
import org.springframework.stereotype.Component;

/**
 * The four steps. Look at what each one takes: a label can only be written from {@link CheckedFacts}, and the later
 * texts only from a {@link CheckedText}. Handing on the model's words unchecked doesn't compile.
 */
@Component
public class Steps {

    private final GatedStep gated;
    private final MakersFile makers;

    Steps(GatedStep gated, MakersFile makers) {
        this.gated = gated;
        this.makers = makers;
    }

    public CheckedFacts readFacts(Run run, ChainRecord record, Exhibit exhibit) {
        return gated.run(run, record, FactsPrompt.request(exhibit, makers),
                reply -> CheckedFacts.check(exhibit, makers, reply), FactsPrompt::repair);
    }

    public CheckedText writeLabel(Run run, ChainRecord record, CheckedFacts facts) {
        return write(run, record, TextKind.LABEL, facts, null);
    }

    public CheckedText writeAudio(Run run, ChainRecord record, CheckedText label) {
        return write(run, record, TextKind.AUDIO, label.facts(), label.text());
    }

    public CheckedText retellForChildren(Run run, ChainRecord record, CheckedText audio) {
        return write(run, record, TextKind.CHILDREN, audio.facts(), audio.text());
    }

    private CheckedText write(Run run, ChainRecord record, TextKind kind, CheckedFacts facts, String textBefore) {
        return gated.run(run, record, TextPrompt.request(kind, facts.exhibit(), facts.sheet(), textBefore),
                reply -> CheckedText.check(facts, kind, reply), TextPrompt::repair);
    }
}
