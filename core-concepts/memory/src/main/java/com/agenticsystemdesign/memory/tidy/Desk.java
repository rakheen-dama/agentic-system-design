package com.agenticsystemdesign.memory.tidy;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.FactWriter;
import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.file.Remark;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.log.Tx;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Where a person puts right what the model misread. A click changes the file, or says why it doesn't. */
@Component
public class Desk {

    /**
     * Points a subject at a sentence.
     *
     * @param from  the first day it holds; null to have it worked out
     * @param place for an address, a key or a parking space: the number of the house, or NEW for the next one
     */
    public record Pointer(Subject subject, long sentence, LocalDate from, String place) { }

    private final Tx writer;
    private final JdbcClient assistant;
    private final Clock clock;

    public Desk(@Qualifier("writer") Tx writer, JdbcClient assistant, Clock clock) {
        this.writer = writer;
        this.assistant = assistant;
        this.clock = clock;
    }

    /**
     * Makes a fact of a remark. Once the fact is struck, the remark is open again: see the view open_remark.
     *
     * @param saw     the fact that the person saw on this subject, or null if they saw none
     * @param subject where it belongs, if not where the reader put it; from and place as in {@link Pointer}
     */
    public long settle(long remark, Long saw, Subject subject, LocalDate from, String place) {
        return change("remark", remark, (db, file) -> {
            Remark open = file.remarks().stream().filter(one -> one.id() == remark).findFirst()
                    .orElseThrow(() -> Refused.conflict("remark " + remark + " is settled already"));
            Subject about = subject != null ? subject : open.subject();
            if (!Objects.equals(saw, file.known(about).map(Fact::id).orElse(null))) {
                throw Refused.conflict(about + " has changed since you looked");
            }
            long fact = addFact(db, file, new Pointer(about, open.sentence().id(), from, place));
            settled(db, fact, "remark_id = ?", remark);
            return fact;
        });
    }

    /** Not worth a fact: it leaves the file and the desk. */
    public void dismiss(long remark) {
        change("remark", remark, (db, file) -> settled(db, null, "remark_id = ?", remark));
    }

    public long point(String customer, Pointer pointer) {
        return writer.inTransaction(customer, db -> addFact(db, file(db, customer), pointer));
    }

    /** What every click that files something goes through. */
    private long addFact(JdbcClient db, CustomerFile file, Pointer pointer) {
        Subject subject = pointer.subject();
        Integer place = place(db, file, pointer);
        LocalDate begins = startOf(file, subject, place, saidOn(db, file, pointer.sentence()));
        long added = FactWriter.addFact(db, file.customerId(), subject, pointer.sentence(),
                pointer.from() != null ? pointer.from() : begins, place);
        settled(db, added, "sentence_id = ? and subject = ?", pointer.sentence(), subject.name());
        file(db, file.customerId()).facts().stream()
                .filter(fact -> fact.id() == added && !fact.everHolds()).findFirst().ifPresent(fact -> {
                    throw Refused.conflict("nothing has changed: it would hold on no day, "
                            + "because place %d ended on %s".formatted(place, Sentence.day(fact.ends())));
                });
        return added;
    }

    /**
     * The rule: a click takes the place of what has begun on the subject at that house, and a new house
     * that of every house before it. What is only announced there has to be struck first. So the new fact
     * begins neither before its house nor before what it replaces, and the same click again finds the same
     * day. A forgotten date that is still to come counts for nothing.
     */
    private static LocalDate startOf(CustomerFile file, Subject subject, Integer place, LocalDate saidOn) {
        List<Fact> replaced = file.replacedBy(subject, place);
        replaced.stream().filter(file::isAnnounced).findFirst().ifPresent(fact -> {
            throw Refused.conflict("fact %d begins on %s: strike that first".formatted(fact.id(),
                    Sentence.day(fact.begins())));
        });
        Stream<LocalDate> begun = replaced.stream().map(Fact::begins).filter(day -> !day.isAfter(file.day()));
        return Stream.concat(begun, Stream.concat(Stream.of(saidOn), file.houseBegins(place).stream()))
                .max(Comparator.naturalOrder()).orElseThrow();
    }

    /** Only the person can say which house a key opens, so they have to. */
    private static Integer place(JdbcClient db, CustomerFile file, Pointer pointer) {
        Subject subject = pointer.subject();
        String named = pointer.place();
        if (!subject.hasPlace()) {
            if (named != null) {
                throw Refused.badRequest(subject + " doesn't belong to a place");
            }
            return null;
        }
        boolean address = subject == Subject.ADDRESS;
        int next = FactWriter.nextPlace(db, file.customerId());
        if (address && "NEW".equals(named)) {
            return next;
        }
        if (named == null || !named.matches("[1-9]\\d{0,3}")) {
            throw Refused.badRequest(subject + " needs a place: its number" + (address ? ", or NEW" : ""));
        }
        int place = Integer.parseInt(named);
        // An address may be filed again for a house whose address was struck: its keys come back with it.
        if (address ? place >= next : place > 1 && file.houseBegins(place).isEmpty()) {
            throw Refused.conflict("there is no place " + place);
        }
        return place;
    }

    /** One that waits for the reader isn't on offer: a fact on it would be in the reader's way. */
    private static LocalDate saidOn(JdbcClient db, CustomerFile file, long sentence) {
        return db.sql("""
                select said_on from sentence s join message m using (message_id)
                where sentence_id = ? and s.customer_id = ? and state <> 'UNREAD'""")
                .params(sentence, file.customerId()).query(LocalDate.class).optional()
                .orElseThrow(() -> Refused.notFound("there is no sentence %d, or nobody has read it yet"
                        .formatted(sentence)));
    }

    // ── Taking back, and joining two places ──────────────────────────

    /** The fact never was. What it had ended is back, and the remark that it was made of: no more to undo. */
    public void strike(long fact) {
        update(fact, "struck_at = now() where fact_id = ? and struck_at is null and sentence_id is not null",
                "it is struck already, or its sentence was forgotten");
    }

    /** Off the list. */
    public void seen(long fact) {
        update(fact, "seen_at = now() where fact_id = ? and seen_at is null", "somebody has seen it already");
    }

    private void update(long fact, String set, String refusal) {
        change("fact", fact, (db, file) -> {
            if (db.sql("update fact set " + set).param(fact).update() == 0) {
                throw Refused.conflict(refusal);
            }
            return fact;
        });
    }

    /** "It's 13 and not 31": no new house. All that is filed under its number gets the number before it. */
    public void samePlace(long address) {
        change("fact", address, (db, file) -> {
            List<Fact> houses = file.facts().stream()
                    .filter(fact -> fact.subject() == Subject.ADDRESS).toList();
            int place = houses.stream().filter(fact -> fact.id() == address).findFirst()
                    .map(Fact::place).orElse(1);
            if (place == 1) {
                throw Refused.conflict("it isn't an address with a place before it");
            }
            int before = houses.stream().mapToInt(Fact::place).filter(one -> one < place).max().orElse(1);
            try {
                for (String table : List.of("fact", "remark")) {
                    db.sql("update " + table + " set place = ? where customer_id = ? and place = ?")
                            .params(before, file.customerId(), place).update();
                }
            } catch (DuplicateKeyException e) {
                throw Refused.conflict("a sentence is on file for both places: strike one of the two first");
            }
            return before;
        });
    }

    /** @param fact what became of an open remark; null if somebody said no */
    private static int settled(JdbcClient db, Long fact, String which, Object... params) {
        return db.sql("update remark set settled_at = now(), settled_by = ? "
                + "where remark_id in (select remark_id from open_remark where " + which + ")")
                .param(fact).params(params).update();
    }

    /** In one transaction, with the file as it is now. */
    private <T> T change(String table, long id, BiFunction<JdbcClient, CustomerFile, T> work) {
        String customer = assistant.sql("select customer_id from %s where %s_id = ?".formatted(table, table))
                .param(id).query(String.class).optional()
                .orElseThrow(() -> Refused.notFound("there is no " + table + " " + id));
        return writer.inTransaction(customer, db -> work.apply(db, file(db, customer)));
    }

    private CustomerFile file(JdbcClient db, String customer) {
        return FileQueries.file(db, customer, LocalDate.now(clock));
    }
}
