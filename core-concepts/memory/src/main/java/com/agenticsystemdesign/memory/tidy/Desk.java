package com.agenticsystemdesign.memory.tidy;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.FactWriter;
import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.log.Tx;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Where a person puts right what the model misread. A click changes the file, or says why it doesn't. */
@Component
public class Desk {

    /**
     * Points a subject at a sentence.
     *
     * @param from  the first day it holds; null to have it worked out
     * @param place for an address, a key or a parking space: the number of the house, or NEW for the next address
     */
    public record Pointer(Subject subject, long sentence, LocalDate from, String place) { }

    private final Tx writer;
    private final JdbcClient assistant;
    private final Clock clock;

    public Desk(Tx writer, JdbcClient assistant, Clock clock) {
        this.writer = writer;
        this.assistant = assistant;
        this.clock = clock;
    }

    // ── Pointing a subject at a sentence ─────────────────────────────

    /**
     * Makes a fact of a remark.
     *
     * @param saw     the fact that the person saw on this subject, or null if they saw none
     * @param subject where it belongs, if not where the reader put it; from and place as in {@link Pointer}
     */
    public long settle(long remark, Long saw, Subject subject, LocalDate from, String place) {
        return writer.of(customerOf("remark", remark), db -> {
            Pointer pointer = db.sql("""
                    select subject, sentence_id from remark where remark_id = :id and settled_at is null""")
                    .param("id", remark).query((row, n) -> new Pointer(subject != null ? subject
                            : Subject.valueOf(row.getString("subject")), row.getLong("sentence_id"), from, place))
                    .optional().orElseThrow(() -> Refused.conflict("remark " + remark + " is settled already"));
            CustomerFile file = file(db, customerOf("remark", remark));
            if (!Objects.equals(saw, file.known(pointer.subject()).map(Fact::id).orElse(null))) {
                throw Refused.conflict(pointer.subject() + " has changed since you looked");
            }
            markSettled(db, remark);
            return point(db, file, pointer);
        });
    }

    /** Not worth a fact: it leaves the file and the desk. */
    public void dismiss(long remark) {
        writer.of(customerOf("remark", remark), db -> markSettled(db, remark));
    }

    public long point(String customer, Pointer pointer) {
        return writer.of(customer, db -> point(db, file(db, customer), pointer));
    }

    private long point(JdbcClient db, CustomerFile file, Pointer pointer) {
        Integer place = place(db, file, pointer);
        refuseIfOneIsAnnounced(file, pointer.subject(), place);
        LocalDate begins = pointer.from() != null ? pointer.from() : begins(db, file, pointer, place);
        long fact = FactWriter.addFact(db, file.customerId(), pointer.subject(), pointer.sentence(), begins, place);
        db.sql("""
                update remark set settled_at = now()
                where sentence_id = :sentence and subject = :subject and settled_at is null""")
                .param("sentence", pointer.sentence()).param("subject", pointer.subject().name()).update();
        file(db, file.customerId()).facts().stream().filter(filed -> filed.id() == fact && !filed.everHolds())
                .findFirst().ifPresent(filed -> {
                    throw Refused.conflict("nothing has changed: it would hold on no day, because place %d ended on %s"
                            .formatted(place, Sentence.day(filed.ends())));
                });
        return fact;
    }

    /** Only the person can say which house a key opens, so they have to. */
    private static Integer place(JdbcClient db, CustomerFile file, Pointer pointer) {
        Subject subject = pointer.subject();
        if (!subject.hasPlace()) {
            if (pointer.place() != null) {
                throw Refused.badRequest(subject + " doesn't belong to a place");
            }
            return null;
        }
        if (pointer.place() == null) {
            throw Refused.badRequest("which place? Name its number" + (subject == Subject.ADDRESS ? ", or NEW" : ""));
        }
        int next = FactWriter.nextPlace(db, file.customerId());
        if (subject == Subject.ADDRESS && pointer.place().equals("NEW")) {
            return next;
        }
        if (!pointer.place().matches("[1-9]\\d{0,3}")) {
            throw Refused.badRequest("a place is a number" + (subject == Subject.ADDRESS ? ", or NEW" : ""));
        }
        int place = Integer.parseInt(pointer.place());
        boolean known = subject == Subject.ADDRESS ? place < next : place == 1 || placeBegins(db, file, place).isPresent();
        if (!known) {
            throw Refused.conflict("there is no place " + place);
        }
        return place;
    }

    /** It would silently replace the one to come. At another place it doesn't: a key for each house may wait. */
    private static void refuseIfOneIsAnnounced(CustomerFile file, Subject subject, Integer place) {
        file.facts().stream().filter(fact -> fact.subject() == subject && Objects.equals(fact.place(), place)
                        && fact.hasWords() && fact.everHolds() && fact.begins().isAfter(file.day()))
                .findFirst().ifPresent(fact -> {
                    throw Refused.conflict("fact %d begins on %s: strike that first".formatted(fact.id(),
                            Sentence.day(fact.begins())));
                });
    }

    /** The latest of three days: the sentence's own, the first of its place, and that of what it replaces. */
    private static LocalDate begins(JdbcClient db, CustomerFile file, Pointer pointer, Integer place) {
        LocalDate said = db.sql("""
                select said_on from sentence join message using (message_id)
                where sentence_id = :id and sentence.customer_id = :customer""").param("id", pointer.sentence())
                .param("customer", file.customerId()).query(LocalDate.class).optional()
                .orElseThrow(() -> Refused.notFound("there is no sentence " + pointer.sentence()));
        Optional<LocalDate> replaced = file.facts().stream().filter(fact -> fact.subject() == pointer.subject()
                && Objects.equals(fact.place(), place)).max(Comparator.comparing(Fact::id)).map(Fact::begins);
        return Stream.of(Optional.of(said), placeBegins(db, file, place), replaced).flatMap(Optional::stream)
                .max(Comparator.naturalOrder()).orElseThrow();
    }

    private static Optional<LocalDate> placeBegins(JdbcClient db, CustomerFile file, Integer place) {
        return db.sql("select begins from place where customer_id = :customer and place = :place")
                .param("customer", file.customerId()).param("place", place).query(LocalDate.class).optional();
    }

    // ── Taking back, and joining two places ──────────────────────────

    /** The fact never was, and what it had ended is back: nothing else has to be undone. */
    public void strike(long fact) {
        changeFact(fact, "struck_at = now() where fact_id = :id and struck_at is null and sentence_id is not null",
                "it is struck already, or its sentence was forgotten");
    }

    /** Off the list. */
    public void seen(long fact) {
        changeFact(fact, "seen_at = now() where fact_id = :id and seen_at is null", "it was seen already");
    }

    private void changeFact(long fact, String change, String refusal) {
        writer.of(customerOf("fact", fact), db -> {
            if (db.sql("update fact set " + change).param("id", fact).update() == 0) {
                throw Refused.conflict(refusal);
            }
            return fact;
        });
    }

    /** "It's 13 and not 31": no new house. All that is filed under its number gets the number before it. */
    public void samePlace(long address) {
        writer.of(customerOf("fact", address), db -> {
            Fact fact = file(db, customerOf("fact", address)).facts().stream().filter(one -> one.id() == address)
                    .findFirst().orElseThrow(() -> Refused.conflict("fact " + address + " is struck"));
            if (fact.subject() != Subject.ADDRESS || fact.place() == 1) {
                throw Refused.conflict("it isn't an address with a place before it");
            }
            for (String table : new String[] {"fact", "remark"}) {
                db.sql("update " + table + """
                         set place = (select coalesce(max(place), 1) from place
                                      where customer_id = :customer and place < :place)
                        where customer_id = :customer and place = :place""")
                        .param("customer", customerOf("fact", address)).param("place", fact.place()).update();
            }
            return address;
        });
    }

    private static int markSettled(JdbcClient db, long remark) {
        return db.sql("update remark set settled_at = now() where remark_id = :id and settled_at is null")
                .param("id", remark).update();
    }

    private CustomerFile file(JdbcClient db, String customer) {
        return FileQueries.file(db, customer, LocalDate.now(clock));
    }

    private String customerOf(String table, long id) {
        return assistant.sql("select customer_id from %s where %s_id = :id".formatted(table, table)).param("id", id)
                .query(String.class).optional().orElseThrow(() -> Refused.notFound("there is no %s %d".formatted(table, id)));
    }
}
