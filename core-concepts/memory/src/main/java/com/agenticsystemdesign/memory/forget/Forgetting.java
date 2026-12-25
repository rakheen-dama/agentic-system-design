package com.agenticsystemdesign.memory.forget;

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
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Forgets a subject: sentences are deleted, and the subject is sealed. After that no fact or remark on it can rest on a
 * sentence that was in the log at that moment, whichever code or model tries: {@code said_after_the_forget}.
 */
@Component
public class Forgetting {

    /** Every sentence, with the subjects that point at it. A fact that was taken back counts for its own subject only. */
    private static final String PREVIEW = """
            with pointer as (
              select sentence_id, subject, true as is_fact from fact
              where customer_id = :customer and (struck_at is null or subject = :subject)
              union
              select sentence_id, subject, false from remark
              where customer_id = :customer and (settled_at is null or subject = :subject))
            select s.sentence_id, said_on, text,
                   case when bool_or(p.subject = :subject) then 'GOES'
                        when bool_or(p.is_fact) then 'STAYS_UNLESS_YOU_REMOVE_IT'
                        else 'GOES_UNLESS_YOU_LET_IT_STAY' end as fate,
                   coalesce(string_agg(case when is_fact then 'a fact on ' else 'an open remark on ' end || p.subject, ', '
                                       order by p.subject, is_fact) filter (where p.subject <> :subject), '') as takes
            from sentence s join message m using (message_id) left join pointer p using (sentence_id)
            where s.customer_id = :customer group by s.sentence_id, said_on, text order by s.sentence_id""";

    private final JdbcClient assistant;
    private final Tx eraser;
    private final Clock clock;

    public Forgetting(JdbcClient assistant, Tx eraser, Clock clock) {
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
        return eraser.of(customer, db -> {
            refuseWhileUnread(db, customer);
            ForgetPreview now = preview(db, customer, subject);
            if (!now.hash().equals(shown)) {
                throw Refused.conflict("the lists have changed since you looked. Look again");
            }
            if (now.ids(Fate.GOES).stream().anyMatch(stays::contains)) {
                throw Refused.badRequest("a sentence that the subject rests on can't stay");
            }
            List<Sentence> stayed = now.lines().stream().map(Line::sentence)
                    .filter(sentence -> stays.contains(sentence.id())).toList();
            if (stayed.size() != stays.stream().distinct().count()) {
                throw Refused.badRequest("the lists don't have every sentence that should stay");
            }
            long newest = db.sql("select coalesce(max(sentence_id), 0) from sentence where customer_id = :customer")
                    .param("customer", customer).query(Long.class).single();
            db.sql("""
                    delete from sentence where customer_id = :customer
                       and sentence_id <> all (string_to_array(:stays, ',')::bigint[])""").param("customer", customer)
                    .param("stays", stays.stream().map(String::valueOf).collect(Collectors.joining(","))).update();
            seal(db, customer, subject, newest);
            return stayed;
        });
    }

    /** The seal is a sentence number, not a time: what counts is what was in the log, whatever its date says. */
    private void seal(JdbcClient db, String customer, Subject subject, long newest) {
        db.sql("""
                update subject set forgotten_through = greatest(forgotten_through, :newest),
                                   forgotten_at = greatest(forgotten_at, :now)
                where customer_id = :customer and name = :subject""").param("newest", newest)
                .param("now", clock.instant().atOffset(ZoneOffset.UTC)).param("customer", customer)
                .param("subject", subject.name()).update();
    }

    /** Deleting it now would lose news that nobody has filed. */
    private static void refuseWhileUnread(JdbcClient db, String customer) {
        long unread = db.sql("select count(*) from message where customer_id = :customer and state = 'UNREAD'")
                .param("customer", customer).query(Long.class).single();
        if (unread > 0) {
            throw Refused.conflict(unread + (unread == 1 ? " message isn't" : " messages aren't") + " read yet");
        }
    }

    private static ForgetPreview preview(JdbcClient db, String customer, Subject subject) {
        return new ForgetPreview(customer, subject, db.sql(PREVIEW).param("customer", customer)
                .param("subject", subject.name()).query((row, n) -> new Line(Fate.valueOf(row.getString("fate")),
                        new Sentence(row.getLong("sentence_id"), row.getObject("said_on", LocalDate.class),
                                row.getString("text")), row.getString("takes"))).list());
    }
}
