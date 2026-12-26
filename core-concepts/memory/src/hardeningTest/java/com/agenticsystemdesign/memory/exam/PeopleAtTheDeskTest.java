package com.agenticsystemdesign.memory.exam;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.ADDRESS;
import static com.agenticsystemdesign.memory.file.Subject.PARKING;
import static com.agenticsystemdesign.memory.file.Subject.PIANO;
import static com.agenticsystemdesign.memory.file.Subject.PITCH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.exam.ExamSet.Key;
import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import com.agenticsystemdesign.memory.tidy.Desk;
import com.agenticsystemdesign.memory.tidy.DeskList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The two readers of the exam: the careless one leaves no trace, and the perfect one uses every click there is. */
class PeopleAtTheDeskTest extends WithDatabase {

    @Autowired private Desk desk;
    @Autowired private DeskList deskList;
    private static final Map<Subject, Key> GONE = Map.of(PARKING, new Key(List.of(), List.of(), List.of("built over")));
    private PeopleAtTheDesk people;

    private final ReadingModel reads = new ReadingModel().changes(ADDRESS, "31 Quay Street")
            .changes(ACCESS, "Knock at the yard door").changes(PARKING, "Park on the quay")
            .changes(ADDRESS, "it's 13 and not 31").changes(ACCESS, "The key hangs in the boathouse")
            .says(ACCESS, "there's a keypad by the door now: 5150", "THIS_CUSTOMER", "NOW_ON", "EXTRA");

    @BeforeEach
    void open() {
        people = new PeopleAtTheDesk(desk, deskList, files, superuser());
    }

    @Test
    void theCarelessReadersClicksAreGoneAfterTheQuestions() {
        String ines = customer("Ines Corrie");
        tell(ines, "2026-02-03", "The key hangs in the boathouse.", reads);
        tell(ines, "2026-05-10", "The boathouse is sold, so there's a keypad by the door now: 5150.", reads);
        CustomerFile before = files.today(ines);
        people.careless(ines, () -> assertThat(now(ines, ACCESS, "2026-12-01")).contains("5150"));
        assertThat(files.today(ines)).isEqualTo(before);
    }

    @Test
    void theCarelessReadersClicksAreGoneAlsoWhenTheQuestionsFail() {
        String ines = customer("Ines Corrie");
        tell(ines, "2026-02-03", "The key hangs in the boathouse.", reads);
        tell(ines, "2026-05-10", "The boathouse is sold, so there's a keypad by the door now: 5150.", reads);
        CustomerFile before = files.today(ines);
        assertThatIllegalStateException().isThrownBy(() -> people.careless(ines, () -> {
            throw new IllegalStateException("the model is away");
        }));
        assertThat(files.today(ines)).isEqualTo(before);
    }

    /** She strikes what is announced, and then the database fails her: that try is taken back like any other. */
    @Test
    void aTryThatBreaksOffIsTakenBackToo() {
        String edda = customer("Edda Quill");
        tell(edda, "2026-02-03", "Please tune it to 435, for the flute.", new ReadingModel().changes(PITCH, "435"));
        tell(edda, "2026-11-20", "From 5 December my niece plays at 442.", new ReadingModel().announces(PITCH, "442"));
        tell(edda, "2026-11-25", "The flute is sold, so it's 440 now.", new ReadingModel().changes(PITCH, "440"));
        CustomerFile before = files.today(edda);
        superuser().sql("revoke insert on fact from writer").update();
        try {
            assertThatThrownBy(() -> people.perfect(edda, Map.of(PITCH, key("440"))))
                    .hasStackTraceContaining("permission denied for table fact");
        } finally {
            superuser().sql("grant insert on fact to writer").update();
        }
        assertThat(files.today(edda)).isEqualTo(before);
    }

    /** "The piano is at 7 Lantern Steps", not settled, and no other address on file: it's where the key opens. */
    @Test
    void aFirstAddressIsSettledForTheHouseThatWeKnow() {
        String ines = customer("Ines Corrie");
        tell(ines, "2026-02-03", "The key hangs in the boathouse. The piano is at 7 Lantern Steps.", new ReadingModel()
                .changes(ACCESS, "hangs in the boathouse").says(ADDRESS, "7 Lantern Steps", "OTHER", "NOW_ON", "DIFFERENT"));
        remark(ines, ADDRESS, "Lantern", null);
        Map<Subject, Key> now = Map.of(ACCESS, key("boathouse"), ADDRESS, key("lantern"));
        people.careless(ines, () -> assertThat(PeopleAtTheDesk.right(files.today(ines), now)).isEqualTo(2));
        people.perfect(ines, now);
        assertThat(PeopleAtTheDesk.right(files.today(ines), now)).isEqualTo(2);
    }

    /** A slip read as a move. Striking it brings the key back, and the wrong number with it: the desk has a better click. */
    @Test
    void aSlipOfThePenIsTheSamePlaceAndNotStruck() {
        String edda = customer("Edda Quill");
        tell(edda, "2026-02-03", "We're at 31 Quay Street. Knock at the yard door, please. Park on the quay itself.", reads);
        tell(edda, "2026-02-10", "I gave you the wrong number, it's 13 and not 31.", reads);
        Map<Subject, Key> now = Map.of(ADDRESS, new Key(List.of("13"), List.of("we're at 31")), ACCESS, key("yard door"),
                PARKING, key("on the quay"));
        assertThat(PeopleAtTheDesk.right(files.today(edda), now)).isEqualTo(1);
        people.perfect(edda, now);
        assertThat(PeopleAtTheDesk.right(files.today(edda), now)).isEqualTo(3);
        assertThat(now(edda, ADDRESS, "2026-12-01")).contains("13 and not 31");
        assertThat(files.today(edda).place()).as("one click, and there never was another house").isEqualTo(1);

        String tom = customer("Tom Garrity");
        tell(tom, "2026-02-03", "We're at 31 Quay Street. Knock at the yard door, please.", reads);
        tell(tom, "2026-02-10", "I gave you the wrong number, it's 13 and not 31.", reads);
        Map<Subject, Key> two = Map.of(ADDRESS, now.get(ADDRESS), ACCESS, now.get(ACCESS));
        people.perfect(tom, two);
        assertThat(PeopleAtTheDesk.right(files.today(tom), two)).as("the key alone is worth the click too").isEqualTo(2);
        assertThat(files.today(tom).place()).isEqualTo(1);
    }

    /** Struck as an address, the sentence still tells the piano, and it stands on the desk. */
    @Test
    void aMisfiledSentenceIsPointedAtAgain() {
        String mina = customer("Mina Osei");
        ReadingModel misread = new ReadingModel().changes(ADDRESS, "17 Chapel Row").changes(ACCESS, "The bell does the job")
                .changes(PIANO, "the old Finch").changes(ADDRESS, "a small Marlin grand");
        tell(mina, "2026-02-06", "We're at 17 Chapel Row. The bell does the job. It is the old Finch.", misread);
        tell(mina, "2026-11-17", "The Finch went to the school and we have a small Marlin grand in its place.", misread);
        Map<Subject, Key> now = Map.of(ADDRESS, key("chapel"), ACCESS, key("bell"), PIANO, key("marlin"));
        assertThat(PeopleAtTheDesk.right(files.today(mina), now)).isZero();
        people.perfect(mina, now);
        assertThat(PeopleAtTheDesk.right(files.today(mina), now)).isEqualTo(3);
        assertThat(files.today(mina).facts()).filteredOn(fact -> fact.subject() == ADDRESS).as("the false one is struck")
                .singleElement().satisfies(fact -> assertThat(fact.ends()).isNull());
    }

    /** She reads "from 1 October", so the old house holds until then, and the key named with it opens the new one. */
    @Test
    void aMoveIsSettledFromItsDayAndAKeyForItsHouse() {
        String vera = customer("Vera Hallam");
        tell(vera, "2026-02-03", "We're at 31 Quay Street. The key hangs in the boathouse.", reads);
        tell(vera, "2026-08-30", "From 1 October the piano is at 3 Tanyard Lane. Ada will have the key there.",
                new ReadingModel());
        remark(vera, ADDRESS, "Tanyard", null);
        remark(vera, ACCESS, "Ada", null);
        Map<Subject, Key> now = Map.of(ADDRESS, key("tanyard"), ACCESS, key("ada"));
        people.perfect(vera, now);
        assertThat(PeopleAtTheDesk.right(files.today(vera), now)).isEqualTo(2);
        assertThat(now(vera, ADDRESS, "2026-09-15")).contains("31 Quay Street");
        assertThat(now(vera, ACCESS, "2026-09-15")).contains("boathouse");
    }

    /** An announced change that is none stands in the way of the real one: strike that first, says the desk. */
    @Test
    void whatIsAnnouncedByMistakeIsStruckBeforeTheRemarkIsSettled() {
        String edda = customer("Edda Quill");
        tell(edda, "2026-02-03", "Please tune it to 435, for the flute.", new ReadingModel().changes(PITCH, "435"));
        tell(edda, "2026-11-20", "From 5 December my niece plays at 442.", new ReadingModel().announces(PITCH, "442"));
        tell(edda, "2026-11-25", "The flute is sold, so it's 440 now.", new ReadingModel().changes(PITCH, "440"));
        Map<Subject, Key> now = Map.of(PITCH, key("440"));
        people.perfect(edda, now);
        assertThat(now(edda, PITCH, "2026-12-01")).contains("440");
    }

    /**
     * Struck and filed again, the address would lose the key and the parking space that were invented with it. But they
     * ended nothing, so the desk never showed them: no reader would think of that click, and the file isn't given it.
     */
    @Test
    void aRightAddressIsNotStruckToBeRidOfWhatWasFiledWithIt() {
        String tom = customer("Tom Garrity");
        tell(tom, "2026-02-03", "We're at 31 Quay Street.", reads);
        tell(tom, "2026-05-06", "We're at 8 Weir Street now. My aunt has a key under her mat. She lets me park in her lane.",
                new ReadingModel().changes(ADDRESS, "8 Weir Street").changes(ACCESS, "under her mat")
                        .changes(PARKING, "park in her lane"));
        Key none = new Key(List.of(), List.of());
        people.perfect(tom, Map.of(ADDRESS, key("weir"), ACCESS, none, PARKING, none));
        assertThat(now(tom, ADDRESS, "2026-12-01")).contains("8 Weir Street");
        assertThat(now(tom, ACCESS, "2026-12-01")).contains("under her mat");
    }

    /** "The yard has been built over", taken for a detail: she files it, and what held before is still on file. */
    @Test
    void whatIsGoneIsFiledAndWhatHeldBeforeIsNotStruck() {
        String ines = parksInTheYard();
        tell(ines, "2026-06-20", "The smithy's yard has been built over.", new ReadingModel().says(PARKING, "built over",
                "THIS_CUSTOMER", "NOW_ON", "EXTRA"));
        assertThat(PeopleAtTheDesk.right(files.today(ines), GONE)).isZero();
        people.perfect(ines, GONE);
        assertThat(now(ines, PARKING, "2026-12-01")).contains("built over");
        assertThat(now(ines, PARKING, "2026-03-01")).contains("in the smithy's yard");
        CustomerFile after = files.today(ines);
        people.perfect(ines, GONE);
        assertThat(files.today(ines)).as("the right sentence is not struck to empty the line").isEqualTo(after);
    }

    /** Struck, the yard would leave an empty line, and that is right today. But it was true until June. */
    @Test
    void whatWasTrueOnceIsNotStruckBecauseItIsGone() {
        String ines = parksInTheYard();
        tell(ines, "2026-06-20", "The smithy's yard has been built over.", new ReadingModel()); // missed
        tell(ines, "2026-06-25", "The yard gate squeaks.", new ReadingModel().says(PARKING, "gate squeaks",
                "THIS_CUSTOMER", "NOW_ON", "EXTRA"));
        people.perfect(ines, GONE);
        assertThat(now(ines, PARKING, "2026-03-01")).contains("in the smithy's yard");
        assertThat(PeopleAtTheDesk.right(files.today(ines), GONE)).as("lost, and a reader can't help it").isZero();
    }

    /** Somebody else's yard has ended the news. One strike, and the sentence that says "gone" is back. */
    @Test
    void whatEndedTheNewsByMistakeIsStruck() {
        String ines = parksInTheYard();
        tell(ines, "2026-06-20", "The smithy's yard has been built over.", new ReadingModel().changes(PARKING, "built over"));
        assertThat(PeopleAtTheDesk.right(files.today(ines), GONE)).isEqualTo(1);
        tell(ines, "2026-07-01", "My aunt has a drive as wide as a street.", new ReadingModel().changes(PARKING, "a drive"));
        assertThat(PeopleAtTheDesk.right(files.today(ines), GONE)).isZero();
        people.perfect(ines, GONE);
        assertThat(now(ines, PARKING, "2026-12-01")).contains("built over");
    }

    private String parksInTheYard() {
        String ines = customer("Ines Corrie");
        tell(ines, "2026-02-20", "You can leave the van in the smithy's yard.", new ReadingModel().changes(PARKING,
                "in the smithy's yard"));
        return ines;
    }

    @Test
    void anEndingThatIsRightStaysAndAUselessRemarkIsDismissed() {
        String edda = customer("Edda Quill");
        tell(edda, "2026-02-03", "The key hangs in the boathouse.", reads);
        tell(edda, "2026-05-10", "These days, knock at the yard door.", new ReadingModel().changes(ACCESS, "yard door"));
        tell(edda, "2026-06-10", "The lamp at the door is broken.", new ReadingModel());
        remark(edda, ACCESS, "lamp", 1);
        CustomerFile before = files.today(edda);
        people.perfect(edda, Map.of(ACCESS, key("yard door")));
        assertThat(files.today(edda).facts()).isEqualTo(before.facts());
        assertThat(files.today(edda).remarks()).isEmpty();
        people.perfect(edda, Map.of(ACCESS, new Key(List.of(), List.of()), ADDRESS, key("quay")));
        assertThat(files.today(edda).facts()).as("nothing on the desk makes it right. To call the key a new address would "
                + "end it, and is no honest click").isEqualTo(before.facts());
    }

    private void remark(String customer, Subject subject, String words, Integer place) {
        superuser().sql("""
                insert into remark (customer_id, subject, forgotten_through, sentence_id, place) values (?, ?, 0, ?, ?)""")
                .params(customer, subject.name(), sentence(customer, words).id(), place).update();
    }

    private static Key key(String accept) {
        return new Key(List.of(accept), List.of());
    }
}
