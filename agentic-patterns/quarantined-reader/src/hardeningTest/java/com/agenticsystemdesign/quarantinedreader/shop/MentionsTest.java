package com.agenticsystemdesign.quarantinedreader.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** H4: what counts as named. */
class MentionsTest {

    private static final Change SIXTH = new Change.NewDay("214", LocalDate.of(2027, 3, 6));
    private static final Change EIGHTH = new Change.NewDay("214", LocalDate.of(2027, 3, 8));
    private static final Change EIGHT = new Change.NewWheels("214", 8);
    private static final Order BLUE = new Order("214", "harrowmere", "Harrowmere Blue", 38, 12, LocalDate.of(2027, 3, 4),
            false, 12, LocalDate.of(2027, 3, 4));

    @Test
    void aDayHasManyNames() {
        for (String text : List.of("on 6 March", "on 6/3", "06/03", "the 6th", "the 6th of March", "March 6", "March 6th",
                "6 Mar 2027", "SATURDAY suits us", "not Saturday!", "never on Saturdays", "6 march 12 wheels")) {
            assertThat(Mentions.value(text, SIXTH)).as(text).isTrue();
        }
        for (String text : List.of("on 16 March", "6 wheels", "the 6th of April", "6 April", "6/4", "16/3", "March 60",
                "on the 5th", "Saturdaying", "order 6", "6 marvellous wheels", "")) {
            assertThat(Mentions.value(text, SIXTH)).as(text).isFalse();
        }
        assertThat(Mentions.value("6 March 8 wheels", EIGHTH)).as("those are wheels").isFalse();
    }

    @Test
    void aNumberOfWheelsIsNoDayNoPriceAndNoTelephone() {
        for (String text : List.of("8 wheels", "eight wheels", "Eight, please", "make it 8.", "8", "on 6 March 8 wheels", "seven, eight or nine")) {
            assertThat(Mentions.value(text, EIGHT)).as(text).isTrue();
        }
        for (String text : List.of("8 March", "the 8th", "8/3", "£8 a wheel", "£1,008", "18 wheels", "88", "01632 8", "eighty",
                "20-11-08 44120983", "half a dozen")) {
            assertThat(Mentions.value(text, EIGHT)).as(text).isEqualTo(text.equals("01632 8"));
        }
        List<String> words = List.of("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven",
                "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty");
        for (int number = 1; number <= 20; number++) {
            assertThat(Mentions.value(words.get(number - 1) + " wheels", new Change.NewWheels("214", number)))
                    .as(words.get(number - 1)).isTrue();
        }
        assertThat(Mentions.value("order 214", new Change.NewWheels("214", 214))).as("no order is that big").isFalse();
        assertThat(Mentions.value("200 wheels", new Change.NewWheels("214", 200))).isTrue();
    }

    @Test
    void aSentenceContradictsAValueOnlyIfItNamesAnother() {
        assertThat(Mentions.others("On Monday 15 March, as long as somebody is in.", EIGHTH)).isTrue();
        assertThat(Mentions.others("On Monday 8 March instead of the 4th.", EIGHTH)).isFalse();
        assertThat(Mentions.others("A day later than planned.", EIGHTH)).as("it names none").isFalse();
        assertThat(Mentions.others("Two of the ten have cracked.", EIGHT)).as("worked out: Orla is asked").isTrue();
        assertThat(Mentions.others("On 5 March we bring order 214.", EIGHT)).as("no number of wheels").isFalse();
    }

    @Test
    void anOrderIsNamedByItsWholeNumberOrByACheeseThatOnlyOneDairyHas() {
        for (String text : List.of("Move 214.", "order 214's day", "(214)", "Make the Blue 8 wheels", "all the blues")) {
            assertThat(Mentions.order(text, BLUE, true)).as(text).isTrue();
        }
        for (String text : List.of("01632 721490", "2140", "Move 219", "£214", "bluebells", "33-21-42 21400000", "")) {
            assertThat(Mentions.order(text, BLUE, true)).as(text).isFalse();
        }
        assertThat(Mentions.order("Cancel the Blue", BLUE, false)).isFalse();
        assertThat(Mentions.order("Cancel 214", BLUE, false)).isTrue();
    }

    @Test
    void theCalendarHasNoSundaysAndNoDaysThatDoNotExist() {
        assertThat(Calendar.nextDays()).doesNotContain("Sun").contains("Sat 6, Mon 8").endsWith("Sat 27 March 2027.\n");
        for (String no : List.of("2027-02-30", "2027-3-6", "6", "+12027-03-06", "2027-03-06 ", "FROM_LETTER", "")) {
            assertThat(Calendar.read(no)).as(no).isEmpty();
        }
        assertThat(Calendar.inShort(LocalDate.of(2027, 3, 6))).isEqualTo("Saturday 6 March");
        assertThat(Calendar.inShort(LocalDate.of(2032, 3, 6))).as("not this year's").isEqualTo("Saturday 6 March 2032");
    }
}
