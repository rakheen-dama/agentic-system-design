package com.agenticsystemdesign.memory.read;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.log.Sentence;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** H7: dates, names and numbers in sentences, and copies that aren't quite word for word. */
class WordsAndDatesTest {

    @Test
    void aDateWithoutAYearIsTheNearestOne() {
        assertThat(dates("From 10 January we're at 3 Tanyard Lane.", "2026-12-10")).containsExactly("2027-01-10");
        assertThat(dates("On 20 December we moved.", "2026-01-05")).containsExactly("2025-12-20");
        assertThat(dates("As of 1 September, or 3rd october 2028.", "2026-07-25"))
                .containsExactly("2026-09-01", "2028-10-03");
        assertThat(dates("On 31 February, or in March.", "2026-02-01")).isEmpty();
        assertThat(dates("From 29 February on.", "2027-10-01")).as("the only one that is near")
                .containsExactly("2028-02-29");
    }

    @Test
    void aDateMayBeWrittenWithAnOrdinal() {
        for (String text : List.of("From the 1st of October we're at 3 Tanyard Lane.", "From October 1st we're there.",
                "From 1st October we're there.", "As of October 1st, 2026, it is Ada.", "It ends on October 1st.",
                "The 1st of October 2026 is the day.")) {
            assertThat(dates(text, "2026-08-30")).as(text).containsExactly("2026-10-01");
        }
        assertThat(DatesInText.in("From the 1st of October on.", LocalDate.parse("2026-08-30"))).singleElement()
                .satisfies(found -> assertThat(found.words()).as("as they stand").isEqualTo("1st of October"));
        assertThat(dates("The 2nd of May or May 22nd.", "2026-04-01")).containsExactly("2026-05-02", "2026-05-22");
    }

    @Test
    void anOrdinalOfSomethingElseIsNoDate() {
        for (String text : List.of("We're on the 1st floor.", "Ring the 2nd bell.", "In October the 1st floor is free.",
                "The 1st floor, October to May.", "From October 2nd bell, please.", "She may 1st ring the bell.",
                "On the 1st of the month.", "It was the 3rd of our pianos.", "From October 1st 4417 opens the door.",
                "Away October 1st-3rd.", "On October 32nd.", "We might march 2nd.")) {
            assertThat(dates(text, "2026-08-30")).as(text).isEmpty();
        }
    }

    /** A code, a phone number and a flat have digits too. In doubt there is no date: then the model isn't offered one. */
    @Test
    void aNumberThatBelongsToSomethingElseIsNoDate() {
        for (String text : List.of("From 1 October 4417 opens the street door.", "From 1 October, 4417 opens it.",
                "From 1 June 0555 0142 is my number.", "From 1 September 441733 is the code.",
                "From 1 October 20261 is the code.", "From 1 October 2026-7 it is.", "We bought it on 1 May 1987.",
                "From 5 November; 1 October 4417 is the code.", "Flat 3 may be easier to find.", "Then 2 march in.", "Number 9 May Street", "No. 9 May Street",
                "Ring 0555 01 October to May.", "Any day from 3-5 May.", "The code is 44.17 May I add.", "It's £3 May day.")) {
            assertThat(dates(text, "2026-08-30")).as(text).isEmpty();
        }
        assertThat(dates("From 1 October 12 Weir Street is home.", "2026-08-30")).as("whichever it is, not a year")
                .containsExactly("2026-10-01");
        assertThat(dates("From 1 October, 2026, we're at 3 Tanyard Lane.", "2026-08-30")).containsExactly("2026-10-01");
        assertThat(dates("From 1 October 2026.", "2026-08-30")).containsExactly("2026-10-01");
        assertThat(dates("We're at 9 May Street", "2026-06-01")).as("known limit: this one still looks like a date")
                .containsExactly("2026-05-09");
    }

    @Test
    void aNewNumberOrNameIsSeenInWhatTheModelCallsTheSame() {
        assertThat(Effect.tellsMoreThan("Ring me on 0555 0142.", "As I said, 0555 0142.")).isFalse();
        assertThat(Effect.tellsMoreThan("Ring me on 0555 0142.", "As I said, 0555 0143.")).isTrue();
        assertThat(Effect.tellsMoreThan("We're at 5 Orchard Close.", "Still at orchard close, 5.")).isFalse();
        assertThat(Effect.tellsMoreThan("The key is with Ada.", "The key is with the Baker now.")).isTrue();
        assertThat(Effect.tellsMoreThan("Mornings are best.", "Mornings, as I'm home then.")).isFalse();
    }

    @Test
    void aCopyFindsTheSentenceThatSharesMostWords() {
        Message message = new Message(1, "vera", Instant.EPOCH, LocalDate.EPOCH, List.of(
                new Sentence(1, LocalDate.EPOCH, "All our locks are new."),
                new Sentence(2, LocalDate.EPOCH, "Ada at number 9 keeps our key now, ring her bell twice.")));
        assertThat(CopyStep.nearest(message, "Ada at number 9 keeps our key now")).get().extracting(Sentence::id)
                .isEqualTo(2L);
        assertThat(CopyStep.nearest(message, "ADA AT NUMBER 9 KEEPS THE KEY")).get().extracting(Sentence::id)
                .isEqualTo(2L);
        assertThat(CopyStep.nearest(message, "The key is with the baker at number 2")).isEmpty();
        assertThat(CopyStep.nearest(message, "")).isEmpty();
        assertThat(CopyStep.nearest(message, "...")).isEmpty();
    }

    private static List<String> dates(String text, String written) {
        return DatesInText.in(text, LocalDate.parse(written)).stream().map(found -> found.date().toString()).toList();
    }
}
