package com.agenticsystemdesign.memory.read;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.FactWriter;
import com.agenticsystemdesign.memory.file.FactWriter.Filed;
import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.log.MessageLog;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.read.CopyStep.Copied;
import com.agenticsystemdesign.memory.run.Run;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Reads the messages that nobody has read, oldest first. The model is asked before the transaction, not inside it. */
@Component
public class Reader {

    private final MessageLog log;
    private final FileQueries files;
    private final CopyStep copyStep;
    private final JudgeStep judgeStep;
    private final FactWriter facts;

    public Reader(MessageLog log, FileQueries files, CopyStep copyStep, JudgeStep judgeStep, FactWriter facts) {
        this.log = log;
        this.files = files;
        this.copyStep = copyStep;
        this.judgeStep = judgeStep;
        this.facts = facts;
    }

    /** If the model stays away, what was read is filed, and the rest stays unread for the next call. */
    public List<Filed> readAll(Run run, String customer, LocalDate through) {
        List<Filed> filed = new ArrayList<>();
        Optional<Message> next = log.nextUnread(customer, through);
        while (next.isPresent()) {
            filed.addAll(read(run, next.get()));
            next = log.nextUnread(customer, through);
        }
        return filed;
    }

    private List<Filed> read(Run run, Message message) {
        CustomerFile file = files.file(message.customerId(), message.on());
        List<Finding> findings = new ArrayList<>();
        try {
            for (Copied copied : copyStep.copy(run, message, file)) {
                Finding found = judge(run, message, copied, file);
                findings.add(found);
                if (found.subject() == Subject.ADDRESS && Effect.of(found, file, false) == Effect.NEW_FACT
                        && found.isAMove(file)) {
                    file = file.withMove(new Fact(Long.MAX_VALUE, Subject.ADDRESS, file.place() + 1, found.sentence(),
                            found.begins(), null, null, false));
                }
            }
        } catch (CopyStep.Unreadable e) {
            facts.unreadable(message);
            return List.of();
        }
        return facts.write(message, findings);
    }

    private Finding judge(Run run, Message message, Copied copied, CustomerFile file) {
        Sentence known = file.known(copied.subject()).map(Fact::sentence).orElse(null);
        Verdict verdict = judgeStep.judge(run, copied.subject(), known, message, copied.sentence()).orElse(null);
        return new Finding(copied.subject(), copied.sentence(), copied.leftover(), known, verdict);
    }
}
