package com.agenticsystemdesign.memory.forget;

import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.forget.ForgetPreview.Fate;
import com.agenticsystemdesign.memory.forget.ForgetPreview.Line;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.log.Tx;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Forgets a subject: sentences are deleted, and the subject is sealed. After that no fact or remark on it can
 * rest on a sentence that was in the log then, whichever code or model tries: {@code said_after_the_forget}.
 */
@Component
public class Forgetting {

    /** Every sentence, with what points at it. A fact that was taken back counts for its own subject only. */
    private static final String PREVIEW = """
            with pointer as (
              select sentence_id, subject, true as is_fact from fact
              where customer_id = :customer and (struck_at is null or subject = :subject)
              union
              select sentence_id, subject, false from remark where customer_id = :customer and subject = :subject
              union
              select sentence_id, subject, false from open_remark where customer_id = :customer)
            select s.sentence_id, said_on, text,
                   case when bool_or(p.subject = :subject) then 'GOES'
                        when bool_or(p.is_fact) then 'STAYS_UNLESS_YOU_REMOVE_IT'
                        else 'GOES_UNLESS_YOU_LET_IT_STAY' end as fate,
                   coalesce(string_agg(case when is_fact then 'a fact on ' else 'an open remark on ' end
                                       || p.subject, ', ' order by p.subject, is_fact)
                            filter (where p.subject <> :subject), '') as takes
            from sentence s join message m using (message_id) left join pointer p using (sentence_id)
            where s.customer_id = :customer group by s.sentence_id, said_on, text order by s.sentence_id""";

    private final JdbcClient assistant;
    private final Tx eraser;
    private final Clock clock;

    public Forgetting(JdbcClient assistant, @Qualifier("eraser") Tx eraser, Clock clock) {
        this.assistant = assistant;
        this.eraser = eraser;
        this.clock = clock;
    }

    public ForgetPreview preview(String customer, Subject subject) {
        return preview(assistant, customer, subject);
    }

    /**
     * The click.
     *
     * @param shown the hash of the preview that the person looked at
     * @param stays every sentence that stays; all others are deleted
     * @return what stayed
     */
    public List<Sentence> confirm(String customer, Subject subject, String shown, List<Long> stays) {
        return eraser.inTransaction(customer, db -> {
            int unread = FileQueries.file(db, customer, LocalDate.now(clock)).unread();
            if (unread > 0) { // deleting it now would lose news that nobody has filed
                throw Refused.conflict(unread + " not read yet: read the messages first");
            }
            ForgetPreview current = preview(db, customer, subject);
            if (!current.hash().equals(shown)) {
                throw Refused.conflict("the lists have changed since you looked. Look again");
            }
            if (current.ids(Fate.GOES).stream().anyMatch(stays::contains)) {
                throw Refused.badRequest("a sentence that the subject rests on can't stay");
            }
            List<Sentence> stayed = current.lines().stream().map(Line::sentence)
                    .filter(sentence -> stays.contains(sentence.id())).toList();
            if (stayed.size() != stays.stream().distinct().count()) {
                throw Refused.badRequest("the lists don't have every sentence that should stay");
            }
            long newest = current.lines().stream().mapToLong(line -> line.sentence().id()).max().orElse(0);
            current.lines().stream().map(line -> line.sentence().id()).filter(id -> !stays.contains(id))
                    .forEach(id -> db.sql("delete from sentence where sentence_id = ?").param(id).update());
            seal(db, customer, subject, newest);
            return stayed;
        });
    }

    /** The seal is a sentence number, not a time: what was in the log counts, whatever its date says. */
    private void seal(JdbcClient db, String customer, Subject subject, long newest) {
        db.sql("""
                update subject set forgotten_through = greatest(forgotten_through, :newest),
                                   forgotten_at = greatest(forgotten_at, :now)
                where customer_id = :customer and name = :subject""").param("newest", newest)
                .param("now", clock.instant().atOffset(ZoneOffset.UTC)).param("customer", customer)
                .param("subject", subject.name()).update();
    }

    private static ForgetPreview preview(JdbcClient db, String customer, Subject subject) {
        return new ForgetPreview(customer, subject, db.sql(PREVIEW).param("customer", customer)
                .param("subject", subject.name()).query((row, n) -> new Line(
                        Fate.valueOf(row.getString("fate")), FileQueries.sentence(row, n),
                        row.getString("takes"))).list());
    }
}
