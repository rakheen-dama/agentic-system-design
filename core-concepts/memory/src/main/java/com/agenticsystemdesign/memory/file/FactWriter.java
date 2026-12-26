package com.agenticsystemdesign.memory.file;

import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Tx;
import com.agenticsystemdesign.memory.read.Effect;
import com.agenticsystemdesign.memory.read.Finding;
import java.sql.Types;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Files what a message tells. It only adds, a fact or a remark: what a fact ends, the view works out. */
@Component
public class FactWriter {

    /** What became of one finding. */
    public record Filed(Finding finding, Effect effect) { }

    private final Tx writer;

    public FactWriter(@Qualifier("writer") Tx writer) {
        this.writer = writer;
    }

    /**
     * Everything that one message tells, and that it has been read: both or neither.
     *
     * @return empty if somebody else has read it meanwhile
     */
    public List<Filed> write(Message message, List<Finding> findings) {
        return writer.inTransaction(message.customerId(), db -> {
            List<Filed> filed = new ArrayList<>();
            if (!mark(db, message, "READ")) {
                return filed;
            }
            boolean late = db.sql("""
                    select exists (select from message
                                   where customer_id = :customer and state = 'READ' and said_at > :at)""")
                    .param("customer", message.customerId())
                    .param("at", message.saidAt().atOffset(ZoneOffset.UTC)).query(Boolean.class).single();
            for (Finding found : findings) {
                CustomerFile file = FileQueries.file(db, message.customerId(), message.on());
                Effect effect = Effect.of(found, file, late);
                switch (effect) {
                    case NEW_FACT -> addFact(db, file, found);
                    case REMARK, DESK_REMARK -> addRemark(db, file, found, effect == Effect.REMARK);
                    case NOTHING -> { }
                }
                filed.add(new Filed(found, effect));
            }
            return filed;
        });
    }

    /** The copy step has failed twice. The file says so, and the next message gets its turn. */
    public void unreadable(Message message) {
        writer.inTransaction(message.customerId(), db -> mark(db, message, "UNREADABLE"));
    }

    private static boolean mark(JdbcClient db, Message message, String state) {
        return db.sql("update message set state = :state where message_id = :id and state = 'UNREAD'")
                .param("state", state).param("id", message.id()).update() == 1;
    }

    private static void addFact(JdbcClient db, CustomerFile file, Finding found) {
        Integer place = found.subject().hasPlace() ? (Integer) file.place() : null;
        if (found.subject() == Subject.ADDRESS && found.isAMove(file)) {
            place = nextPlace(db, file.customerId());
        }
        addFact(db, file.customerId(), found.subject(), found.sentence().id(), found.begins(), place);
    }

    /** Each house that we hear of gets the next number. */
    public static int nextPlace(JdbcClient db, String customer) {
        return db.sql("select coalesce(max(place), 1) + 1 from fact where customer_id = :customer")
                .param("customer", customer).query(Integer.class).single();
    }

    /** The database refuses what was said before the forget, another customer's words, and a click twice. */
    public static long addFact(JdbcClient db, String customer, Subject subject, long sentence,
                               LocalDate begins, Integer place) {
        return db.sql("""
                insert into fact (customer_id, subject, forgotten_through, sentence_id, starts_on, place)
                select customer_id, name, forgotten_through, :sentence, :begins, :place
                from subject where customer_id = :customer and name = :subject
                on conflict do nothing returning fact_id""")
                .param("sentence", sentence).param("begins", begins).param("place", place)
                .param("customer", customer).param("subject", subject.name()).query(Long.class)
                .optional().orElseThrow(() -> onFile(db, subject, sentence, begins, place));
    }

    /** On file, and still not what the file says? Then something else has begun since, or on the same day. */
    private static Refused onFile(JdbcClient db, Subject subject, long sentence, LocalDate begins, Integer place) {
        return Refused.conflict("nothing has changed: that is on file already, as fact " + db.sql("""
                select f.fact_id || coalesce('. Fact ' || n.fact_id
                                             || ' has taken its place: strike that first, if it is wrong', '')
                from fact f left join period p using (fact_id)
                  left join fact n on n.fact_id = p.ended_by and n.sentence_id is not null
                where f.sentence_id = :sentence and f.subject = :subject and f.starts_on = :begins
                  and (f.subject = 'ADDRESS' or f.place is not distinct from :place) and f.struck_at is null""")
                .param("sentence", sentence).param("subject", subject.name()).param("begins", begins)
                .param("place", place, Types.INTEGER).query(String.class).single());
    }

    private static void addRemark(JdbcClient db, CustomerFile file, Finding found, boolean inFile) {
        db.sql("""
                insert into remark (customer_id, subject, forgotten_through, sentence_id, in_file, place)
                select customer_id, name, forgotten_through, :sentence, :inFile, :place
                from subject where customer_id = :customer and name = :subject""")
                .param("sentence", found.sentence().id()).param("inFile", inFile)
                .param("place", inFile && found.subject().goesWithTheHouse() ? (Integer) file.place() : null)
                .param("customer", file.customerId()).param("subject", found.subject().name()).update();
    }
}
