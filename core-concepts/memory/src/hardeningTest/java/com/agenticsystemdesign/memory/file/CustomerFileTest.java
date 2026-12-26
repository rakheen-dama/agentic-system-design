package com.agenticsystemdesign.memory.file;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.log.Sentence;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What the file shows on another day or at another house, and what it only counts. */
class CustomerFileTest {

    private static final Fact ROW = address(1, 1, "2026-02-03", "2026-10-01");
    private static final Fact LANE = address(2, 2, "2026-10-01", null);

    @Test
    void anExceptionAtTheOldHouseIsNotShownAtTheNewOne() {
        Remark away = new Remark(1, Subject.ACCESS, 1, sentence(3, "2026-07-02", "Ada is away this week."), true);
        assertThat(file("2026-07-03", List.of(ROW, LANE), away).print(false)).contains("Ada is away");
        assertThat(file("2026-07-03", List.of(ROW, LANE), away).notes()).isEmpty();
        CustomerFile october = file("2026-10-02", List.of(ROW, LANE), away);
        assertThat(october.print(false)).doesNotContain("Ada is away");
        assertThat(october.notes()).as("it still waits for a person").containsExactly("Waiting at the desk: ACCESS 1");
    }

    @Test
    void anEarlierDayDoesNotShowWhatWasSaidLater() {
        Remark later = new Remark(1, Subject.TIMES, null, sentence(3, "2026-07-02", "Mornings are fine too."), true);
        assertThat(file("2026-07-01", List.of(ROW), later).print(false)).doesNotContain("Mornings");
        assertThat(file("2026-07-01", List.of(ROW, LANE)).print(false)).as("the move was announced on 30 August")
                .doesNotContain("from 1 October 2026 on");
        assertThat(file("2026-08-30", List.of(ROW, LANE)).print(false)).contains("from 1 October 2026 on: ");
        Fact later2 = new Fact(3, Subject.ADDRESS, 3, LANE.sentence(), LocalDate.parse("2026-12-01"), null, null, false);
        assertThat(file("2026-08-30", List.of(ROW, later2, LANE)).print(false)).as("of two, the one that is next")
                .contains("from 1 October 2026 on: ").doesNotContain("from 1 December 2026 on: ");
    }

    @Test
    void whatOnlyTheDeskHasIsCountedForEachSubject() {
        Sentence sentence = sentence(3, "2026-07-02", "Whatever it was.");
        CustomerFile file = new CustomerFile("vera", "Vera Hallam", LocalDate.parse("2026-12-01"), List.of(), List.of(
                new Remark(1, Subject.PITCH, null, sentence, false), new Remark(2, Subject.ACCESS, null, sentence,
                        false),
                new Remark(3, Subject.PITCH, null, sentence, false), new Remark(4, Subject.PIANO, null, sentence,
                        true)), 2, 1);
        assertThat(file.notes()).containsExactly("Waiting at the desk: ACCESS 1, PITCH 2", "2 messages not read yet",
                "1 message could not be read");
        assertThat(file.print(false)).doesNotContain("Waiting", "not read");
    }

    private static CustomerFile file(String day, List<Fact> facts, Remark... remarks) {
        return new CustomerFile("vera", "Vera Hallam", LocalDate.parse(day), facts, List.of(remarks), 0, 0);
    }

    private static Fact address(long id, int place, String begins, String ends) {
        return new Fact(id, Subject.ADDRESS, place, sentence(id, id == 1 ? "2026-02-03" : "2026-08-30", "House " + id),
                LocalDate.parse(begins), ends == null ? null : LocalDate.parse(ends), null, false);
    }

    private static Sentence sentence(long id, String on, String text) {
        return new Sentence(id, LocalDate.parse(on), text);
    }
}
