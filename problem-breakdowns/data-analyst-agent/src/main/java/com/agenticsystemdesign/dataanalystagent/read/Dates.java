package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.desk.Calendar;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Finds the days that a question is about. A phrase that people use for different days isn't here, or only where it is
 * clear: "the past month", "the week of 18 March", which is a Wednesday. Then its words stay, for a person to see.
 */
final class Dates {

    private static final String WEEKDAY = "(monday|tuesday|wednesday|thursday|friday|saturday|sunday)";
    private static final String ON = "(?:" + WEEKDAY + ",? )?";
    private static final String DAY = "(?:the )?(\\d{1,2})(?:st|nd|rd|th)?";
    private static final String MONTH = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?"
            + "|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\b\\.?";
    private static final String OF_MONTH = "(?: of)? " + MONTH;
    private static final String TO = " ?(?:to|and|until|till|-|–) ?";
    private static final String FROM = "(?:from |between )?";

    private final LocalDate today;
    private final Period data;
    private final List<Phrase<Period>> phrases;

    Dates(Calendar calendar) {
        today = calendar.today();
        data = calendar.data();
        LocalDate yesterday = today.minusDays(1); // the data ends there
        LocalDate newYear = today.withDayOfYear(1);
        String year = "(?: " + today.getYear() + ")?";
        phrases = List.of(
                // A longer phrase stands before its parts: "week of 16 March" before "16 March" before "March".
                phrase("(?:the )?week (?:of|commencing|starting|beginning) (?:monday )?" + DAY + OF_MONTH + year,
                        m -> days(on(DayOfWeek.MONDAY, day(m.group(1), m.group(2))), 7)),
                phrase("(?:the )?weekend of " + DAY + "(?:" + TO + DAY + ")?" + OF_MONTH + year,
                        m -> weekend(on(DayOfWeek.SATURDAY, day(m.group(1), m.group(3))),
                                m.group(2) == null ? null : day(m.group(2), m.group(3)))),
                phrase("(?:since|from) the (?:start|beginning) of the year\\b|(?:so far )?in " + today.getYear()
                        + "\\b", m -> new Period(newYear, yesterday)),
                phrase(FROM + MONTH + " " + DAY + TO + "(?:" + MONTH + " )?" + DAY + "\\b",
                        m -> span(m, day(m.group(2), m.group(1)),
                                day(m.group(4), m.group(3) == null ? m.group(1) : m.group(3)))),
                phrase(FROM + DAY + OF_MONTH + " to (?:the )?end of " + MONTH,
                        m -> new Period(day(m.group(1), m.group(2)), month(m.group(3)).to())),
                phrase(FROM + ON + DAY + "(?:" + OF_MONTH + ")?" + TO + ON + DAY + OF_MONTH + year,
                        m -> span(m, day(m.group(1), m.group(2), m.group(3) == null ? m.group(6) : m.group(3)),
                                day(m.group(4), m.group(5), m.group(6)))),
                phrase(ON + DAY + OF_MONTH + year, m -> days(day(m.group(1), m.group(2), m.group(3)), 1)),
                phrase(ON + MONTH + " " + DAY + "\\b" + year,
                        m -> days(notAYear(m, day(m.group(1), m.group(3), m.group(2))), 1)),
                phrase(FROM + MONTH + " (?:to|and|until|through) " + MONTH + year,
                        m -> months(m, month(m.group(1)), month(m.group(2)))),
                phrase(MONTH + year + "(?! \\d)", m -> month(m.group(1))),
                phrase("(?:last weekend|the weekend(?: just gone)?|(?:this|the) past weekend)\\b(?! of)",
                        m -> calendar.lastWeekend()),
                phrase("(?:last week|the week just gone)\\b", m -> calendar.lastWeek()),
                phrase("(?:this week(?: so far)?|the week so far)\\b",
                        m -> new Period(calendar.lastWeek().to().plusDays(1), yesterday)),
                phrase("last month\\b", m -> calendar.lastMonth()),
                phrase("this month(?: so far)?\\b", m -> new Period(today.withDayOfMonth(1), yesterday)),
                phrase("(?:this year(?: so far| to date)?|(?:the )?year (?:so far|to date)|ytd|so far this year)\\b",
                        m -> new Period(newYear, yesterday)),
                phrase("yesterday\\b", m -> days(yesterday, 1)),
                phrase("today\\b", m -> days(today, 1)),
                // On a Tuesday, "last Monday" can be yesterday or a week before: only "Monday" is found then.
                phrase("(?:last|this past) " + WEEKDAY + "\\b(?! \\d)",
                        m -> days(notThisWeek(latest(m.group(1))), 1)),
                // "Every Saturday" and "a Saturday" aren't the latest one.
                phrase("(?<!\\b(?:a|each|every) )" + WEEKDAY + "\\b(?! \\d)", m -> days(latest(m.group(1)), 1)));
    }

    Found<Period> in(String text) {
        return Found.in(text, phrases);
    }

    /**
     * The part of a period that has data, if any: a day without data would look like one without sales. A period that
     * starts in an earlier year has none. "December and January" must not become January.
     */
    Optional<Period> covered(Period asked) {
        return asked.from().getYear() < data.from().getYear() ? Optional.empty() : asked.overlap(data);
    }

    /** A date that isn't in the calendar, or a period that ends before it starts, is no meaning at all. */
    private static Phrase<Period> phrase(String regex, Function<MatchResult, Period> meaning) {
        return Phrase.of(regex, match -> {
            try {
                return List.of(meaning.apply(match));
            } catch (DateTimeException | IllegalArgumentException e) {
                return List.of();
            }
        });
    }

    private static Period days(LocalDate first, int count) {
        return new Period(first, first.plusDays(count - 1));
    }

    private LocalDate latest(String weekday) {
        return today.with(TemporalAdjusters.previous(weekday(weekday)));
    }

    private LocalDate notThisWeek(LocalDate date) {
        if (date.isAfter(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusDays(1))) {
            throw new DateTimeException("this week's or last week's?");
        }
        return date;
    }

    /** "March 25" may be the 25th, or March of last year. "25 March" and "March 25th" are clear. */
    private static LocalDate notAYear(MatchResult match, LocalDate date) {
        if (match.group(1) == null && match.group().matches(".* 2[0-6]")) {
            throw new DateTimeException("a day or a year: " + match.group());
        }
        return date;
    }

    private static LocalDate on(DayOfWeek weekday, LocalDate date) {
        if (date.getDayOfWeek() != weekday) {
            throw new DateTimeException(date + " isn't a " + weekday);
        }
        return date;
    }

    /** @param sunday as in "the weekend of 21 and 22 March", or null */
    private static Period weekend(LocalDate saturday, LocalDate sunday) {
        if (sunday != null && !sunday.equals(saturday.plusDays(1))) {
            throw new DateTimeException(sunday + " isn't the day after " + saturday);
        }
        return days(saturday, 2);
    }

    /** "4 to 11 April" means the days between them too, "4 and 11 April" doesn't. */
    private static Period span(MatchResult match, LocalDate from, LocalDate to) {
        return unbroken(match, new Period(from, to), from.plusDays(1).equals(to));
    }

    private static Period months(MatchResult match, Period from, Period to) {
        return unbroken(match, new Period(from.from(), to.to()), from.to().plusDays(1).equals(to.from()));
    }

    private static Period unbroken(MatchResult match, Period period, boolean neighbours) {
        String words = match.group();
        if (words.contains(" and ") && !words.startsWith("between") && !neighbours) {
            throw new DateTimeException("two dates with a gap: " + words);
        }
        return period;
    }

    private LocalDate day(String day, String month) {
        return LocalDate.of(today.getYear(), monthOf(month), Integer.parseInt(day));
    }

    /** @param weekday as in "Saturday 11 April", or null; a wrong one makes the date doubtful */
    private LocalDate day(String weekday, String day, String month) {
        LocalDate date = day(day, month);
        return weekday == null ? date : on(weekday(weekday), date);
    }

    /** A month that hasn't come yet this year is last year's. */
    private Period month(String name) {
        YearMonth month = YearMonth.of(today.getYear(), monthOf(name));
        month = month.isAfter(YearMonth.from(today)) ? month.minusYears(1) : month;
        return new Period(month.atDay(1), month.atEndOfMonth());
    }

    private static Month monthOf(String name) {
        String letters = name.substring(0, 3).toUpperCase(Locale.ROOT);
        return Stream.of(Month.values()).filter(month -> month.name().startsWith(letters)).findFirst().orElseThrow();
    }

    private static DayOfWeek weekday(String name) {
        return DayOfWeek.valueOf(name.toUpperCase(Locale.ROOT));
    }
}
