package com.agenticsystemdesign.memory.read;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.Month;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Finds dates such as "1 October". Code reads them: the day on which a fact begins is never the model's word.
 * A number counts only if nothing else may own it. In "From 1 October 4417 opens the door", 4417 could be a
 * year or a code, so there is no date in it.
 */
public final class DatesInText {

    /** The day stands alone, not as in "0555 01", "3-5" or "Flat 3". */
    private static final String DAY = "(?<![\\p{L}\\p{Sc}\\d]|\\d[ .,/-]|\\b(?i:flat|number|no|no\\.) )(\\d{1,2})";
    /** Last, a longer number after the month. "may" and "march" are other words. */
    private static final Pattern DATE = Pattern.compile(DAY + "(?:st|nd|rd|th)? (?!may\\b|march\\b)((?i:"
            + Arrays.stream(Month.values()).map(Month::name).collect(Collectors.joining("|"))
            + "))\\b(?:,? (\\d{3}[\\d-]*))?");

    /** @param words as they stand in the text */
    public record Found(String words, LocalDate date) { }

    private DatesInText() { }

    /**
     * Without a year, it is the one that puts the date nearest to the day on which it was written.
     *
     * @return empty also if a number after a month can't be a year near that day: who knows what it is?
     */
    public static List<Found> in(String text, LocalDate written) {
        List<Integer> years = IntStream.rangeClosed(written.getYear() - 2, written.getYear() + 2).boxed()
                .toList();
        List<Found> dates = new ArrayList<>();
        for (MatchResult match : DATE.matcher(text).results().toList()) {
            String number = match.group(3);
            if (number != null && years.stream().map(String::valueOf).noneMatch(number::equals)) {
                return List.of();
            }
            years.stream().filter(year -> number == null || number.equals(String.valueOf(year)))
                    .map(year -> date(year, match)).filter(Objects::nonNull)
                    .min(Comparator.comparingLong(date -> Math.abs(ChronoUnit.DAYS.between(written, date))))
                    .ifPresent(date -> dates.add(new Found(match.group(), date)));
        }
        return dates;
    }

    private static LocalDate date(int year, MatchResult match) {
        try {
            return LocalDate.of(year, Month.valueOf(match.group(2).toUpperCase(Locale.ROOT)),
                    Integer.parseInt(match.group(1)));
        } catch (DateTimeException e) {
            return null; // 31 February
        }
    }
}
