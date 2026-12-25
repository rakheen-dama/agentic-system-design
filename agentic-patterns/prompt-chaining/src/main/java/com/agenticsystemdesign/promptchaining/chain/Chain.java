package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.check.CheckedFacts;
import com.agenticsystemdesign.promptchaining.check.CheckedText;
import com.agenticsystemdesign.promptchaining.gateway.ModelException;
import com.agenticsystemdesign.promptchaining.run.LimitException;
import com.agenticsystemdesign.promptchaining.run.Run;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * The chain: four steps in a fixed order, each with its gate. A first run and a resumed one take the same path; what an
 * earlier pass has paid for comes out of the {@link ChainRecord}.
 */
@Component
public class Chain {

    private final Steps steps;

    public Chain(Steps steps) {
        this.steps = steps;
    }

    /**
     * One pass over the chain.
     *
     * @param correctedNotes the notes as a person has corrected them, or null to go on with the ones it has
     * @return what this pass did: DONE with three texts, or STOPPED with the step and the reasons, and no text
     */
    public ChainReport run(Run run, ChainRecord record, List<String> correctedNotes) {
        record.passLock().lock(); // one pass at a time; a second one waits here, and changes nothing before its turn
        try {
            record.startPass(run.id(), correctedNotes);
            takeSteps(run, record);
            return record.report();
        } finally {
            record.endPass();
            record.passLock().unlock();
        }
    }

    private void takeSteps(Run run, ChainRecord record) {
        try {
            CheckedFacts facts = steps.readFacts(run, record, record.exhibit());
            CheckedText label = steps.writeLabel(run, record, facts);
            CheckedText audio = steps.writeAudio(run, record, label);
            CheckedText children = steps.retellForChildren(run, record, audio);
            record.done(label, audio, children);
        } catch (ChainStopped stop) {
            record.stopped(stop.reasons());
        } catch (LimitException | ModelException e) { // no step or money left, or the model is down
            record.stopped(List.of(e.getMessage()));
        }
    }
}
