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

/** Finds dates such as "1 October". Code reads them: the day on which a fact begins is never the model's word. */
public final class DatesInText {

    private static final Pattern DATE = Pattern.compile("\\b(\\d{1,2})(?:st|nd|rd|th)? ("
            + Arrays.stream(Month.values()).map(Month::name).collect(Collectors.joining("|"))
            + ")\\b(?: (\\d{4}))?", Pattern.CASE_INSENSITIVE);

    /** @param words as they stand in the text */
    public record Found(String words, LocalDate date) { }

    private DatesInText() { }

    /** Without a year, it is the one that puts the date nearest to the day on which it was written. */
    public static List<Found> in(String text, LocalDate written) {
        List<Found> dates = new ArrayList<>();
        DATE.matcher(text).results().forEach(match -> {
            IntStream years = match.group(3) != null ? IntStream.of(Integer.parseInt(match.group(3)))
                    : IntStream.rangeClosed(written.getYear() - 1, written.getYear() + 1);
            years.mapToObj(year -> date(year, match)).filter(Objects::nonNull)
                    .min(Comparator.comparingLong(date -> Math.abs(ChronoUnit.DAYS.between(written, date))))
                    .ifPresent(date -> dates.add(new Found(match.group(), date)));
        });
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
