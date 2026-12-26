package com.agenticsystemdesign.memory.tidy;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.log.Tx;
import com.agenticsystemdesign.memory.read.CopyStep;
import com.agenticsystemdesign.memory.read.CopyStep.Copied;
import com.agenticsystemdesign.memory.read.JudgeStep;
import com.agenticsystemdesign.memory.read.Verdict;
import com.agenticsystemdesign.memory.read.Verdict.About;
import com.agenticsystemdesign.memory.run.LimitException;
import com.agenticsystemdesign.memory.run.Run;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Reads once more what nothing in the file points at, each sentence by itself. It can only point, for a
 * person at the desk: its login can't write a fact, and the answer step never sees what it adds.
 */
@Component
public class TidyUp {

    private static final int MOST = 40;

    /** @param looked how many sentences it has read; pointed: what it adds to the desk */
    public record Report(int looked, List<Copied> pointed) { }

    private final JdbcClient assistant;
    private final CopyStep copyStep;
    private final JudgeStep judgeStep;
    private final Tx tidyUpLogin;

    public TidyUp(JdbcClient assistant, CopyStep copyStep, JudgeStep judgeStep,
                  @Qualifier("tidyUpLogin") Tx tidyUpLogin) {
        this.assistant = assistant;
        this.copyStep = copyStep;
        this.judgeStep = judgeStep;
        this.tidyUpLogin = tidyUpLogin;
    }

    public Report run(Run run, CustomerFile file) {
        List<Sentence> loose = loose(file.customerId());
        List<Copied> pointed = new ArrayList<>();
        for (Sentence sentence : loose) {
            try {
                look(run, sentence, file, pointed);
            } catch (LimitException e) {
                return new Report(loose.indexOf(sentence), pointed); // what it has pointed at is on the desk
            }
        }
        return new Report(loose.size(), pointed);
    }

    /** Reads one sentence as if it were a message, and points at it if a person should see it. */
    private void look(Run run, Sentence sentence, CustomerFile file, List<Copied> pointed) {
        String customer = file.customerId();
        Message alone = new Message(0, customer, sentence.on().atStartOfDay().toInstant(ZoneOffset.UTC),
                sentence.on(), List.of(sentence));
        try {
            // First every verdict, then the remarks: the next pass skips a sentence that has one.
            List<Copied> worthALook = copyStep.copy(run, alone, file).stream()
                    .filter(copied -> isWorthALook(run, copied, alone, file)).toList();
            worthALook.stream().filter(copied -> point(customer, copied.subject(), sentence)).forEach(pointed::add);
        } catch (CopyStep.Unreadable e) {
            // it stays loose, and the next run tries again
        }
    }

    /** What no fact and no remark points at, also of messages that couldn't be read. The newest first. */
    private List<Sentence> loose(String customer) {
        return assistant.sql("""
                select sentence_id, said_on, text from sentence s join message m using (message_id)
                where s.customer_id = :customer and state <> 'UNREAD'
                  and not exists (select from fact f where f.sentence_id = s.sentence_id)
                  and not exists (select from remark r where r.sentence_id = s.sentence_id)
                order by s.sentence_id desc limit :most""").param("customer", customer).param("most", MOST)
                .query(FileQueries::sentence).list();
    }

    private boolean isWorthALook(Run run, Copied copied, Message alone, CustomerFile file) {
        Sentence known = file.known(copied.subject()).map(Fact::sentence).orElse(null);
        if (known != null && !known.on().isBefore(copied.sentence().on())) {
            return false; // the file has something newer, or from the same day: a limit
        }
        Verdict says = judgeStep.judge(run, copied.subject(), known, alone, copied.sentence()).orElse(null);
        if (says == null) {
            return !copied.leftover();
        }
        if (copied.leftover() && says.file() != Verdict.File.DIFFERENT || says.file() == Verdict.File.SAME) {
            return false;
        }
        // Somebody else's number may be the one to ring, "just this week".
        return says.about() == About.THIS_CUSTOMER
                || copied.sentence().text().chars().anyMatch(Character::isDigit);
    }

    /** False if the subject was forgotten after this was said, or the sentence is gone meanwhile. */
    private boolean point(String customer, Subject subject, Sentence sentence) {
        return tidyUpLogin.inTransaction(customer, db -> db.sql("""
                insert into remark (customer_id, subject, forgotten_through, sentence_id)
                select u.customer_id, name, forgotten_through, sentence_id
                from subject u join sentence s on s.customer_id = u.customer_id and s.sentence_id = :sentence
                where u.customer_id = :customer and name = :subject and sentence_id > forgotten_through
                on conflict do nothing""").param("sentence", sentence.id()).param("customer", customer)
                .param("subject", subject.name()).update() == 1);
    }
}
