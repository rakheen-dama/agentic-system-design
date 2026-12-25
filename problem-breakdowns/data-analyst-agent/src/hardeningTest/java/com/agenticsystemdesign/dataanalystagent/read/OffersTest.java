package com.agenticsystemdesign.dataanalystagent.read;

import static com.agenticsystemdesign.dataanalystagent.support.Readers.ALL;
import static com.agenticsystemdesign.dataanalystagent.support.Readers.CINEMAS;
import static com.agenticsystemdesign.dataanalystagent.support.Readers.COAST;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.dataanalystagent.answer.Questions;
import com.agenticsystemdesign.dataanalystagent.catalogue.Catalogue;
import com.agenticsystemdesign.dataanalystagent.desk.Calendar;
import com.agenticsystemdesign.dataanalystagent.desk.Films;
import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.desk.Person;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.run.Runs;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** A click agrees to exactly what was shown: this figure and version, these cinemas and days, to this person. */
class OffersTest extends WithDatabase {

    private static final String STUDENTS = "How many student tickets did we sell at the Coast by week last month?";

    @Autowired private QuestionReader reader;
    @Autowired private FigurePicker picker;
    @Autowired private Offers offers;
    @Autowired private Questions questions;
    @Autowired private Runs runs;
    @Autowired private JdbcClient records;

    private UUID question;

    private List<Offer> ask(String text, Sight sight) {
        question = questions.open(new Person("Edda", Login.ALL), text);
        model.enqueueReply("{\"figures\": [\"tickets_sold\"]}");
        return ((Outcome.Offered) reader.read(question, text, sight, runs.start())).offers();
    }

    @Test
    void aClickAgreesToWhatWasShownAndToNothingElse() {
        Offer shown = ask(STUDENTS, ALL).getFirst();
        Reading reading = ((Outcome.Agreed) reader.agree(question, shown.id(), ALL)).reading();
        assertThat(reading.meaning()).isEqualTo(shown.meaning().orElseThrow());
        assertThat(reading.meaning().period().from()).isEqualTo(LocalDate.of(2026, 3, 1));
        assertThat(reading.agreement()).isEqualTo(
                new Agreement.Asker(shown.id(), "Edda", STUDENTS, List.of("student", "sell")));

        Offer film = ask("How many children's tickets for Otters! yesterday", ALL).getFirst();
        assertThat(((Outcome.Agreed) reader.agree(question, film.id(), ALL)).reading().meaning())
                .isEqualTo(film.meaning().orElseThrow());
    }

    /** "Last month" and "yesterday" were days when they were shown, and they stay those days. */
    @Test
    void theDaysDoNotMoveWhenTheClockDoes() {
        Offer shown = ask("How many student tickets did we sell yesterday?", ALL).getFirst();
        QuestionReader tomorrow = new QuestionReader(new Catalogue(), new Films(List.of()),
                new Calendar(LocalDate.of(2026, 4, 15), new Period(LocalDate.of(2026, 1, 2), LocalDate.of(2026, 4, 14))),
                picker, offers);
        assertThat(((Outcome.Agreed) tomorrow.agree(question, shown.id(), ALL)).reading().meaning().period())
                .isEqualTo(new Period(LocalDate.of(2026, 4, 13), LocalDate.of(2026, 4, 13)));
    }

    /** An offer without a name is for the cinemas that this person saw then, and it says how many. */
    @Test
    void whoSeesOtherCinemasByNowHasToAskAgain() {
        Offer four = ask("How many student tickets did we sell last month?", COAST).getFirst();
        assertOutdated(four, ALL);
        Offer eight = ask("How many student tickets did we sell last month?", ALL).getFirst();
        assertOutdated(eight, COAST);
        Offer region = ask(STUDENTS, ALL).getFirst();
        assertOutdated(region, new Sight(CINEMAS, CINEMAS.subList(4, 8)));
        Offer one = ask("How many student tickets did we sell at Tidewell last month?", ALL).getFirst();
        assertOutdated(one, new Sight(CINEMAS, CINEMAS.subList(4, 8)));
        Offer still = ask("How many student tickets did we sell at Tidewell last month?", ALL).getFirst();
        assertThat(reader.agree(question, still.id(), COAST)).isInstanceOf(Outcome.Agreed.class);
    }

    @Test
    void anotherVersionOfTheFigureIsNotWhatWasShown() {
        Offer shown = ask(STUDENTS, ALL).getFirst();
        superuser().sql("INSERT INTO desk.figures VALUES ('tickets_sold', 99, '{}') ON CONFLICT DO NOTHING").update();
        superuser().sql("UPDATE desk.offers SET version = 99 WHERE id = ?").param(shown.id()).update();
        assertOutdated(shown, ALL);
    }

    private void assertOutdated(Offer offer, Sight sight) {
        assertThat(reader.agree(question, offer.id(), sight))
                .isEqualTo(new Outcome.Decline("That offer is out of date. Please ask again."));
    }

    @Test
    void ofTwentyClicksAtOnceOneCounts() throws Exception {
        List<Offer> shown = ask(STUDENTS, ALL);
        try (var clicks = Executors.newFixedThreadPool(20)) {
            List<Callable<Boolean>> all = IntStream.range(0, 20).<Callable<Boolean>>mapToObj(i -> () -> {
                try {
                    reader.agree(question, shown.get(i % 2).id(), ALL);
                    return true;
                } catch (AlreadyChosen e) {
                    return false;
                }
            }).toList();
            int won = 0;
            for (var click : clicks.invokeAll(all)) {
                won += click.get() ? 1 : 0;
            }
            assertThat(won).isEqualTo(1);
        }

        UUID first = question;
        UUID other = ask(STUDENTS, ALL).getFirst().id();
        assertThatThrownBy(() -> reader.agree(first, other, ALL)).isInstanceOf(AlreadyChosen.class);
        reader.giveBack(first);
        assertThatThrownBy(() -> reader.agree(first, other, ALL)).as("another question's offer")
                .isInstanceOf(AlreadyChosen.class);
        assertThat(reader.agree(first, shown.getLast().id(), ALL)).as("given back").isEqualTo(new Outcome.OneOff());
    }

    /** What the types promise, once more where the rows are. Every statement here runs as the app's own login. */
    @Test
    void theDatabaseRefusesAnOfficialRowThatNobodyAgreedTo() {
        List<Offer> others = ask(STUDENTS, ALL);
        UUID otherQuestion = question;
        List<Offer> shown = ask(STUDENTS, ALL);
        UUID offer = shown.getFirst().id();
        refused("no agreement", null, null);
        refused("both", "a sentence", offer);
        refused("not chosen yet", null, offer);
        refused("another question's", null, others.getFirst().id());
        reader.agree(otherQuestion, others.getFirst().id(), ALL);
        refused("another question's choice", null, others.getFirst().id());
        for (String change : List.of("UPDATE desk.offers SET leaves_out = '{}'", "DELETE FROM desk.offers",
                "UPDATE desk.questions SET question = 'x'", "UPDATE desk.results SET sentence = 'x'")) {
            assertThatThrownBy(() -> records.sql(change).update()).as(change).rootCause()
                    .hasMessageContaining("permission denied");
        }
        assertThatThrownBy(() -> records.sql("UPDATE desk.questions SET chosen = ? WHERE id = ?")
                .params(others.getLast().id(), question).update()).isInstanceOf(DataIntegrityViolationException.class);

        reader.agree(question, shown.getLast().id(), ALL);
        refused("the query was chosen", null, shown.getLast().id());
        reader.giveBack(question);
        reader.agree(question, offer, ALL);
        insert(null, offer);
        assertThatThrownBy(() -> reader.giveBack(question)).as("it has a result")
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private void refused(String why, String sentence, UUID offer) {
        assertThatThrownBy(() -> insert(sentence, offer)).as(why).isInstanceOf(DataIntegrityViolationException.class);
    }

    private void insert(String sentence, UUID offer) {
        records.sql("""
                INSERT INTO desk.results (id, question_id, login, sql, columns, rows, cut_off, data_through, ran_at, figure,
                  version, sentence, offer) VALUES (?, ?, 'ALL', '', '[]', '[]', false, now(), now(), 'tickets_sold', 1, ?, ?)""")
                .params(UUID.randomUUID(), question, sentence, offer).update();
    }

    @Test
    void whatIsShownWasSavedBefore() {
        List<Offer> shown = ask(STUDENTS, ALL);
        assertThat(records.sql("SELECT id FROM desk.offers WHERE question_id = ? ORDER BY place").param(question)
                .query(UUID.class).list()).isEqualTo(shown.stream().map(Offer::id).collect(Collectors.toList()));
    }
}
