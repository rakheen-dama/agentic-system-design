package com.agenticsystemdesign.quarantinedreader.shop;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

/** The day on which the example happens, and how days are written in prompts and reports. */
public final class Calendar {

    public static final LocalDate TODAY = LocalDate.of(2027, 3, 1);

    private static final LocalDate LAST_LISTED = TODAY.plusDays(26);

    private Calendar() { }

    /** Every day on which something can be delivered: small models get weekdays wrong without it. */
    public static String nextDays() {
        String days = TODAY.plusDays(1).datesUntil(LAST_LISTED).filter(day -> day.getDayOfWeek() != DayOfWeek.SUNDAY)
                .map(day -> write(day, "EEE d")).collect(Collectors.joining(", "));
        return "The next days: %s, %s, %s.\n".formatted(write(TODAY, "EEE d MMMM"), days,
                write(LAST_LISTED, "EEE d MMMM yyyy"));
    }

    /** "Saturday 6 March 2027", as the models read it. */
    public static String inFull(LocalDate day) {
        return write(day, "EEEE d MMMM yyyy");
    }

    /** "Saturday 6 March", as Orla reads it. Another year is never left out. */
    public static String inShort(LocalDate day) {
        return day.getYear() == TODAY.getYear() ? write(day, "EEEE d MMMM") : inFull(day);
    }

    /** A day as a model has to write it, such as 2027-03-06; empty for 2027-02-30 or "the 6th". */
    public static Optional<LocalDate> read(String day) {
        try {
            return day.matches("\\d{4}-\\d\\d-\\d\\d") ? Optional.of(LocalDate.parse(day)) : Optional.empty();
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    private static String write(LocalDate day, String pattern) {
        return day.format(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH));
    }
}
