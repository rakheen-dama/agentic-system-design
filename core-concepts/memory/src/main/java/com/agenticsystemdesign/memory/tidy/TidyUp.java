package com.agenticsystemdesign.memory.tidy;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.log.Tx;
import com.agenticsystemdesign.memory.read.CopyStep;
import com.agenticsystemdesign.memory.read.CopyStep.Copied;
import com.agenticsystemdesign.memory.read.JudgeStep;
import com.agenticsystemdesign.memory.read.Verdict;
import com.agenticsystemdesign.memory.read.Verdict.About;
import com.agenticsystemdesign.memory.run.Run;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Reads once more what nothing in the file points at, each sentence by itself. It can point, for a person at the desk: its
 * login can't write a fact, and the answer step never sees what it adds.
 */
@Component
public class TidyUp {

    private static final int MOST = 40;

    /** What it adds to the desk. */
    public record Pointed(Subject subject, Sentence sentence) { }

    /** @param looked how many sentences it has read */
    public record Report(int looked, List<Pointed> pointed) { }

    private final JdbcClient assistant;
    private final CopyStep copyStep;
    private final JudgeStep judgeStep;
    private final Tx tidyUp;

    public TidyUp(JdbcClient assistant, CopyStep copyStep, JudgeStep judgeStep, Tx tidyUpLogin) {
        this.assistant = assistant;
        this.copyStep = copyStep;
        this.judgeStep = judgeStep;
        this.tidyUp = tidyUpLogin;
    }

    public Report run(Run run, CustomerFile file) {
        String customer = file.customerId();
        List<Sentence> loose = loose(customer);
        List<Pointed> pointed = new ArrayList<>();
        for (Sentence sentence : loose) {
            Message alone = new Message(0, customer, sentence.on().atStartOfDay().toInstant(ZoneOffset.UTC),
                    sentence.on(), List.of(sentence));
            try {
                for (Copied copied : copyStep.copy(run, alone, file)) {
                    if (isWorthALook(run, copied, alone, file) && point(customer, copied.subject(), sentence)) {
                        pointed.add(new Pointed(copied.subject(), sentence));
                    }
                }
            } catch (CopyStep.Unreadable e) {
                continue; // it stays loose, and the next run tries again
            }
        }
        return new Report(loose.size(), pointed);
    }

    /** What no fact and no remark points at, also of messages that couldn't be read. The newest first. */
    private List<Sentence> loose(String customer) {
        return assistant.sql("""
                select sentence_id, said_on, text from sentence s join message m using (message_id)
                where s.customer_id = :customer and state <> 'UNREAD'
                  and not exists (select from fact f where f.sentence_id = s.sentence_id)
                  and not exists (select from remark r where r.sentence_id = s.sentence_id)
                order by s.sentence_id desc limit :most""").param("customer", customer).param("most", MOST)
                .query((row, n) -> new Sentence(row.getLong("sentence_id"), row.getObject("said_on", LocalDate.class),
                        row.getString("text"))).list();
    }

    private boolean isWorthALook(Run run, Copied copied, Message alone, CustomerFile file) {
        Sentence known = file.known(copied.subject()).map(Fact::sentence).orElse(null);
        if (known != null && !known.on().isBefore(copied.sentence().on())) {
            return false; // the file has something newer
        }
        Verdict says = judgeStep.judge(run, copied.subject(), known, alone, copied.sentence()).orElse(null);
        if (says == null) {
            return !copied.leftover();
        }
        if (copied.leftover() && says.file() != Verdict.File.DIFFERENT || says.file() == Verdict.File.SAME) {
            return false;
        }
        // Somebody else's number may be the one to ring, "just this week".
        return says.about() == About.THIS_CUSTOMER || copied.sentence().text().chars().anyMatch(Character::isDigit);
    }

    /** False if the subject was forgotten after this was said, or the sentence is gone meanwhile. */
    private boolean point(String customer, Subject subject, Sentence sentence) {
        return tidyUp.of(customer, db -> db.sql("""
                insert into remark (customer_id, subject, forgotten_through, sentence_id)
                select u.customer_id, name, forgotten_through, sentence_id
                from subject u join sentence s on s.customer_id = u.customer_id and s.sentence_id = :sentence
                where u.customer_id = :customer and name = :subject and sentence_id > forgotten_through
                on conflict do nothing""").param("sentence", sentence.id()).param("customer", customer)
                .param("subject", subject.name()).update() == 1);
    }
}
