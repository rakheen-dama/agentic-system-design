package com.agenticsystemdesign.memory.naive;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.read.CopyStep;
import com.agenticsystemdesign.memory.read.CopyStep.Copied;
import com.agenticsystemdesign.memory.run.Run;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Without the fix: a file with dates, where the newest sentence on a subject ends the one before it. */
@Component
public class LatestWins {

    private final CopyStep copyStep;

    public LatestWins(CopyStep copyStep) {
        this.copyStep = copyStep;
    }

    /** The file that comes out. It isn't stored; the real one is only there for the name and the day. */
    public CustomerFile write(Run run, CustomerFile file, List<Message> messages) {
        List<Fact> ended = new ArrayList<>();
        Map<Subject, Fact> current = new EnumMap<>(Subject.class);
        for (Message message : messages) {
            for (Copied copied : copyStep.copies(run, message)) {
                Integer place = copied.subject().hasPlace() ? 1 : null;
                Fact newest = new Fact(copied.sentence().id(), copied.subject(), place, copied.sentence(),
                        message.on(), null, null, false);
                Fact before = current.put(copied.subject(), newest);
                if (before != null) {
                    ended.add(before.endedBy(newest));
                }
            }
        }
        ended.addAll(current.values());
        return new CustomerFile(file.customerId(), file.name(), file.day(), ended, List.of(), 0, 0);
    }
}
