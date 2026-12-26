package com.agenticsystemdesign.memory.tidy;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.ADDRESS;
import static com.agenticsystemdesign.memory.file.Subject.PITCH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.file.FactWriter;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Tx;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import com.agenticsystemdesign.memory.tidy.Desk.Pointer;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

/** H9: a click that can't be right says why, and changes nothing. */
class DeskRefusalsTest extends WithDatabase {

    @Autowired private Desk desk;
    @Autowired private DeskList deskList;
    @Autowired @Qualifier("writer") private Tx writer;

    private final ReadingModel reads = new ReadingModel().changes(ADDRESS, "at 31 Quay Street").changes(ACCESS,
            "yard door")
            .changes(ADDRESS, "moved to 2 Sluice Lane").announces(ADDRESS, "3 Tanyard Lane").changes(PITCH, "to 440")
            .announces(PITCH, "it should be 442");
    private String edda;

    @BeforeEach
    void eddaHasMoved() {
        edda = customer("Edda Quill");
        tell(edda, "2026-02-03", "The piano is at 31 Quay Street. Knock at the yard door. Please tune it to 440.",
                reads);
        tell(edda, "2026-02-10", "We have moved to 2 Sluice Lane.", reads);
        tell(edda, "2026-02-20", "Ada had the key at Quay Street.", reads);
    }

    @Test
    void aKeyNeedsAPlaceThatThereIs() {
        refused(ACCESS, "Ada had", null, null, Refused.Kind.BAD_REQUEST, "ACCESS needs a place: its number");
        refused(ACCESS, "Ada had", null, "NEW", Refused.Kind.BAD_REQUEST, "ACCESS needs a place: its number");
        refused(ACCESS, "Ada had", null, "0", Refused.Kind.BAD_REQUEST, "ACCESS needs a place: its number");
        refused(ADDRESS, "Ada had", null, null, Refused.Kind.BAD_REQUEST, "ADDRESS needs a place: its number, or NEW");
        refused(PITCH, "Ada had", null, "1", Refused.Kind.BAD_REQUEST, "PITCH doesn't belong to a place");
        refused(ACCESS, "Ada had", null, "7", Refused.Kind.CONFLICT, "there is no place 7");
        refused(ADDRESS, "Ada had", null, "3", Refused.Kind.CONFLICT, "there is no place 3");
    }

    @Test
    void aFactThatWouldHoldOnNoDayIsNotFiled() {
        refused(ACCESS, "Ada had", null, "1", Refused.Kind.CONFLICT, "place 1 ended on 10 February 2026");
        desk.point(edda, new Pointer(ACCESS, sentence(edda, "Ada had").id(), LocalDate.parse("2026-02-05"), "1"));
        assertThat(now(edda, ACCESS, "2026-02-09")).as("with a day on which it did hold").contains("Ada");
        desk.point(edda, new Pointer(ACCESS, sentence(edda, "yard door").id(), null, "2"));
        assertThat(now(edda, ACCESS, "2026-02-10")).as("from the day its place begins").contains("yard door");
    }

    /** One place at a time: with one key announced for the new house, another can be filed for the old one. */
    @Test
    void anAnnouncedFactIsInTheWayAtItsOwnPlaceOnly() {
        clock.set("2026-09-10T10:00:00Z");
        tell(edda, "2026-08-30", "From 1 October the piano is at 3 Tanyard Lane.", reads);
        desk.point(edda, new Pointer(ACCESS, sentence(edda, "yard door").id(), null, "3"));
        refused(ACCESS, "Ada had", null, "3", Refused.Kind.CONFLICT, "begins on 1 October 2026: strike that first");
        desk.point(edda, new Pointer(ACCESS, sentence(edda, "Ada had").id(), null, "2"));
        assertThat(now(edda, ACCESS, "2026-09-30")).contains("Ada had");
        assertThat(now(edda, ACCESS, "2026-10-01")).contains("yard door");

        tell(edda, "2026-09-01", "From 1 November it should be 442.", reads);
        refused(PITCH, "Ada had", null, null, Refused.Kind.CONFLICT, "begins on 1 November 2026: strike that first");
    }

    /** "We're moving a fortnight later." The desk still lists the struck house, and its keys come back with it. */
    @Test
    void aMovePutOffKeepsTheKeysOfItsHouse() {
        clock.set("2026-09-10T10:00:00Z");
        tell(edda, "2026-08-30", "From 1 October the piano is at 3 Tanyard Lane.", reads);
        desk.point(edda, new Pointer(ACCESS, sentence(edda, "yard door").id(), null, "3"));
        desk.strike(fact(edda, ADDRESS, "Tanyard"));
        assertThat(now(edda, ACCESS, "2026-10-20")).isNull();
        refused(ACCESS, "Ada had", null, "3", Refused.Kind.CONFLICT, "there is no place 3");
        assertThat(deskList.waiting().stream().filter(one -> one.customer().equals(edda)).findFirst().orElseThrow()
                .places())
                .anySatisfy(place -> {
                    assertThat(place.number()).isEqualTo(3);
                    assertThat(place.address()).contains("Tanyard");
                    assertThat(place.struck()).isTrue();
                });
        desk.point(edda, new Pointer(ADDRESS, sentence(edda, "Tanyard").id(), LocalDate.parse("2026-10-15"), "3"));
        assertThat(now(edda, ACCESS, "2026-10-14")).isNull();
        assertThat(now(edda, ACCESS, "2026-10-15")).contains("yard door");
    }

    @Test
    void aStaleClickOrAnUnknownNumberIsRefused() {
        tell(edda, "2026-03-01", "Some of us say to 440, some don't.", new ReadingModel().says(PITCH,
                "Some of us say to 440",
                "THIS_CUSTOMER", "NOW_ON", "EXTRA"));
        long remark = remark(edda, PITCH, "Some of us");
        refuses(() -> desk.settle(remark, null, null, null, null), "PITCH has changed since you looked");
        refuses(() -> desk.settle(remark, 999_999L, null, null, null), "PITCH has changed since you looked");
        desk.settle(remark, fact(edda, PITCH, "Please tune it to 440"), null, null, null);
        refuses(() -> desk.settle(remark, fact(edda, PITCH, "Some of us"), null, null, null), "is settled already");
        refuses(() -> desk.dismiss(999_999), "there is no remark 999999");
        refuses(() -> desk.strike(999_999), "there is no fact 999999");
        refuses(() -> desk.point(edda, new Pointer(PITCH, 999_999, null, null)), "there is no sentence 999999");
        String tom = customer("Tom Garrity");
        long theirs = sentence(edda, "Ada had").id();
        refuses(() -> desk.point(tom, new Pointer(PITCH, theirs, null, null)), "there is no sentence");
        assertThatThrownBy(() -> writer.inTransaction(tom, db -> FactWriter.addFact(db, tom, PITCH, theirs,
                LocalDate.parse("2026-03-01"), null))).as("the database knows whose it is")
                .hasMessageContaining("fact_sentence_id_customer_id_fkey");
    }

    @Test
    void aLineWithoutWordsCannotBeStruckAndPlaceOneHasNothingBeforeIt() {
        long street = fact(edda, ADDRESS, "Quay Street");
        refuses(() -> desk.samePlace(street), "it isn't an address with a place before it");
        refuses(() -> desk.samePlace(fact(edda, PITCH, "440")), "it isn't an address with a place before it");
        desk.seen(fact(edda, ADDRESS, "Sluice"));
        refuses(() -> desk.seen(fact(edda, ADDRESS, "Sluice")), "somebody has seen it already");
        assertThat(deskList.waiting()).noneMatch(one -> one.customer().equals(edda));

        superuser().sql("delete from sentence where customer_id = ? and text like '%Sluice%'").param(edda).update();
        long forgotten = file(edda, "2026-12-01").facts().stream().filter(fact -> !fact.hasWords()).findFirst()
                .orElseThrow().id();
        refuses(() -> desk.strike(forgotten), "its sentence was forgotten");
        assertThatThrownBy(() -> superuser().sql("update fact set struck_at = now() where fact_id = ?").param(forgotten)
                .update()).hasMessageContaining("a_line_without_words_is_not_struck");
        assertThat(now(edda, ADDRESS, "2026-12-01")).as("and Quay Street isn't back").isNull();
    }

    private void refused(Subject subject, String words, String from, String place, Refused.Kind kind, String why) {
        int facts = file(edda, "2026-12-01").facts().size();
        assertThatThrownBy(() -> desk.point(edda, new Pointer(subject, sentence(edda, words).id(),
                from == null ? null : LocalDate.parse(from), place))).hasMessageContaining(why)
                .isInstanceOfSatisfying(Refused.class, e -> assertThat(e.kind()).isEqualTo(kind));
        assertThat(file(edda, "2026-12-01").facts()).hasSize(facts);
    }

    private static void refuses(org.assertj.core.api.ThrowableAssert.ThrowingCallable click, String why) {
        assertThatThrownBy(click).isInstanceOf(Refused.class).hasMessageContaining(why);
    }
}
