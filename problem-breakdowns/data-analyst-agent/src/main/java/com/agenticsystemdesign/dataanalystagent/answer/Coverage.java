package com.agenticsystemdesign.dataanalystagent.answer;

import com.agenticsystemdesign.dataanalystagent.desk.Closure;
import com.agenticsystemdesign.dataanalystagent.desk.Closures;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import com.agenticsystemdesign.dataanalystagent.read.Reading;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * How much of its own period each line of an answer covers. A week of which two days were asked for, or in which a
 * cinema was closed, can't be compared with a whole one.
 */
final class Coverage {

    private final Reading reading;
    private final List<Closure> closures;

    Coverage(Reading reading, Closures closures) {
        this.reading = reading;
        this.closures = closures.in(reading);
    }

    /** @param key a line's first cell, such as "2026-03-02" for a week */
    String label(String key) {
        return switch (reading.split()) {
            case NONE, CINEMA, REGION, FILM -> key;
            case DAY -> Wording.date("EEEE d MMMM", whole(key).from());
            case WEEK -> "week of " + Wording.date("d MMMM", whole(key).from());
            case MONTH -> Wording.date("MMMM", whole(key).from());
        };
    }

    /** What is missing, such as "2 of 7 days". Empty for a line that can be ranked. */
    String gaps(String key) {
        Period whole = whole(key);
        Period part = whole.overlap(reading.period()).orElseThrow();
        List<String> gaps = new ArrayList<>();
        if (part.days() < whole.days()) {
            gaps.add("%d of %d days".formatted(part.days(), whole.days()));
        }
        for (Closure closure : closures) {
            if (closure.days().overlap(part).isPresent() && adds(key, closure.cinema())) {
                String who = key.equals(closure.cinema()) ? "" : closure.cinema() + " ";
                gaps.add("%sclosed for %d of %d days".formatted(who, closure.days().overlap(part).get().days(),
                        part.days()));
            }
        }
        return String.join("; ", gaps);
    }

    /** What a line would have to cover: "week", or "period" for a line that isn't one of time. */
    String unit() {
        return switch (reading.split()) {
            case DAY, WEEK, MONTH -> reading.split().name().toLowerCase(Locale.ROOT);
            case NONE, CINEMA, REGION, FILM -> "period";
        };
    }

    private Period whole(String key) {
        return switch (reading.split()) {
            case NONE, CINEMA, REGION, FILM -> reading.period();
            case DAY -> new Period(LocalDate.parse(key), LocalDate.parse(key));
            case WEEK -> new Period(LocalDate.parse(key), LocalDate.parse(key).plusDays(6));
            case MONTH -> new Period(YearMonth.parse(key).atDay(1), YearMonth.parse(key).atEndOfMonth());
        };
    }

    /** Whether the sales of this cinema are in this line. */
    private boolean adds(String key, String cinema) {
        return switch (reading.split()) {
            case CINEMA -> key.equals(cinema);
            case REGION -> reading.place().cinemas().stream()
                    .anyMatch(one -> one.name().equals(cinema) && one.region().equals(key));
            case NONE, FILM, DAY, WEEK, MONTH -> true;
        };
    }
}
