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
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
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

    /**
     * Makes a fact of a remark.
     *
     * @param saw     the fact that the person saw on this subject, or null if they saw none
     * @param subject where it belongs, if not where the reader put it; from and place as in {@link Pointer}
     */
    public long settle(long remark, Long saw, Subject subject, LocalDate from, String place) {
        return change("remark", remark, (db, file) -> {
            Pointer pointer = file.remarks().stream().filter(open -> open.id() == remark).findFirst()
                    .map(open -> new Pointer(subject != null ? subject : open.subject(), open.sentence().id(), from, place))
                    .orElseThrow(() -> Refused.conflict("remark " + remark + " is settled already"));
            if (!Objects.equals(saw, file.known(pointer.subject()).map(Fact::id).orElse(null))) {
                throw Refused.conflict(pointer.subject() + " has changed since you looked");
            }
            settled(db, "remark_id = ?", remark);
            return point(db, file, pointer);
        });
    }

    /** Not worth a fact: it leaves the file and the desk. */
    public void dismiss(long remark) {
        change("remark", remark, (db, file) -> settled(db, "remark_id = ?", remark));
    }

    public long point(String customer, Pointer pointer) {
        return writer.of(customer, db -> point(db, file(db, customer), pointer));
    }

    private long point(JdbcClient db, CustomerFile file, Pointer pointer) {
        Subject subject = pointer.subject();
        Integer place = place(db, file, pointer);
        List<Fact> before = file.facts().stream().filter(fact -> fact.subject() == subject
                && Objects.equals(fact.place(), place)).toList();
        // The new one would silently replace it. At another place it doesn't: a key for each house may wait.
        before.stream().filter(fact -> fact.hasWords() && fact.everHolds() && fact.begins().isAfter(file.day()))
                .findFirst().ifPresent(fact -> {
                    throw Refused.conflict("fact %d begins on %s: strike that first".formatted(fact.id(),
                            Sentence.day(fact.begins())));
                });
        // The latest of three days: the sentence's own, the first of its place, and that of what it replaces.
        LocalDate begins = Stream.of(Optional.of(saidOn(db, file, pointer.sentence())), placeBegins(db, file, place),
                before.stream().max(Comparator.comparing(Fact::id)).map(Fact::begins))
                .flatMap(Optional::stream).max(Comparator.naturalOrder()).orElseThrow();
        long added = FactWriter.addFact(db, file.customerId(), subject, pointer.sentence(),
                pointer.from() != null ? pointer.from() : begins, place);
        settled(db, "sentence_id = ? and subject = ?", pointer.sentence(), subject.name());
        file(db, file.customerId()).facts().stream().filter(fact -> fact.id() == added && !fact.everHolds())
                .findFirst().ifPresent(fact -> {
                    throw Refused.conflict("nothing has changed: it would hold on no day, because place %d ended on %s"
                            .formatted(place, Sentence.day(fact.ends())));
                });
        return added;
    }

    /** Only the person can say which house a key opens, so they have to. */
    private static Integer place(JdbcClient db, CustomerFile file, Pointer pointer) {
        boolean address = pointer.subject() == Subject.ADDRESS;
        String named = pointer.place();
        if (!pointer.subject().hasPlace() && named == null) {
            return null;
        }
        if (!pointer.subject().hasPlace() || named == null
                || !named.matches("[1-9]\\d{0,3}") && !(address && named.equals("NEW"))) {
            throw Refused.badRequest(pointer.subject() + (pointer.subject().hasPlace()
                    ? " needs a place: its number" + (address ? ", or NEW" : "") : " doesn't belong to a place"));
        }
        int next = FactWriter.nextPlace(db, file.customerId());
        int place = named.equals("NEW") ? next : Integer.parseInt(named);
        // An address may be filed again for a house whose address was struck: its keys come back with it.
        if (address ? place > next || place == next && !named.equals("NEW")
                : place > 1 && placeBegins(db, file, place).isEmpty()) {
            throw Refused.conflict("there is no place " + place);
        }
        return place;
    }

    private static Optional<LocalDate> placeBegins(JdbcClient db, CustomerFile file, Integer place) {
        return db.sql("select begins from place where customer_id = ? and place = ?").params(file.customerId(), place)
                .query(LocalDate.class).optional();
    }

    private static LocalDate saidOn(JdbcClient db, CustomerFile file, long sentence) {
        return db.sql("""
                select said_on from sentence s join message m using (message_id)
                where sentence_id = ? and s.customer_id = ?""").params(sentence, file.customerId())
                .query(LocalDate.class).optional()
                .orElseThrow(() -> Refused.notFound("there is no sentence " + sentence));
    }

    // ── Taking back, and joining two places ──────────────────────────

    /** The fact never was, and what it had ended is back: nothing else has to be undone. */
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
            Integer place = file.facts().stream().filter(fact -> fact.id() == address
                    && fact.subject() == Subject.ADDRESS).findFirst().map(Fact::place).orElse(1);
            if (place == 1) {
                throw Refused.conflict("it isn't an address with a place before it");
            }
            int before = db.sql("select coalesce(max(place), 1) from place where customer_id = ? and place < ?")
                    .params(file.customerId(), place).query(Integer.class).single();
            for (String table : List.of("fact", "remark")) {
                db.sql("update " + table + " set place = ? where customer_id = ? and place = ?")
                        .params(before, file.customerId(), place).update();
            }
            return before;
        });
    }

    private static int settled(JdbcClient db, String which, Object... params) {
        return db.sql("update remark set settled_at = now() where settled_at is null and " + which).params(params)
                .update();
    }

    /** In one transaction, with the file as it is now. */
    private <T> T change(String table, long id, BiFunction<JdbcClient, CustomerFile, T> work) {
        String customer = assistant.sql("select customer_id from %s where %s_id = ?".formatted(table, table)).param(id)
                .query(String.class).optional().orElseThrow(() -> Refused.notFound("there is no " + table + " " + id));
        return writer.of(customer, db -> work.apply(db, file(db, customer)));
    }

    private CustomerFile file(JdbcClient db, String customer) {
        return FileQueries.file(db, customer, LocalDate.now(clock));
    }
}
