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
        assertThat(dates("Number 9 May Street", "2026-06-01")).as("a street can look like a date")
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
