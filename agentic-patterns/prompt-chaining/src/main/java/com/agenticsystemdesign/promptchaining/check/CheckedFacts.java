package com.agenticsystemdesign.promptchaining.check;

import com.agenticsystemdesign.promptchaining.check.Outcome.NoAnswer;
import com.agenticsystemdesign.promptchaining.check.Outcome.Passed;
import com.agenticsystemdesign.promptchaining.check.Outcome.Refused;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.exhibit.Maker;
import com.agenticsystemdesign.promptchaining.exhibit.MakersFile;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Facts that passed the gate. There is no other way to get one: the constructor is private, and {@link #check} is its
 * only caller. A record wouldn't do, because everybody may call a public record's constructor.
 */
public final class CheckedFacts {

    private final Exhibit exhibit;
    private final FactSheet sheet;

    private CheckedFacts(Exhibit exhibit, FactSheet sheet) {
        this.exhibit = exhibit;
        this.sheet = sheet;
    }

    /**
     * The gate after step one. It can tell when a maker wasn't working in that year. It can't tell who made the object:
     * somebody from the file who only sold it passes.
     */
    public static Outcome<CheckedFacts> check(Exhibit exhibit, MakersFile makers, String reply) {
        FactSheet sheet = FactSheet.read(reply);
        if (FactSheet.NOT_LISTED.equals(sheet.maker())) {
            return new NoAnswer<>("the model found nobody from the makers file who made this; a person has to look");
        }
        if (sheet.maker() == null || sheet.madeYear() == null) {
            return new Refused<>(List.of("the reply isn't the JSON that was asked for"));
        }

        List<Integer> years = exhibit.yearsInNotes();
        if (years.isEmpty()) {
            return new Refused<>(List.of("made_year: there is no year in the notes"));
        }

        List<String> problems = new ArrayList<>();
        boolean yearIsInNotes = years.contains(sheet.madeYear());
        if (!yearIsInNotes) {
            problems.add("made_year: %d isn't in the notes; the years there are %s".formatted(sheet.madeYear(),
                    years.stream().map(String::valueOf).collect(Collectors.joining(", "))));
        }

        Maker maker = makers.find(sheet.maker()).orElse(null);
        if (maker == null) {
            problems.add("maker: %s isn't in the makers file".formatted(sheet.maker()));
        } else if (yearIsInNotes && !maker.workedIn(sheet.madeYear())) {
            problems.add(notWorking(maker, "in " + sheet.madeYear()));
        } else if (!yearIsInNotes && years.stream().noneMatch(maker::workedIn)) {
            problems.add(notWorking(maker, "in any of those years"));
        }
        return problems.isEmpty() ? new Passed<>(new CheckedFacts(exhibit, sheet)) : new Refused<>(problems);
    }

    private static String notWorking(Maker maker, String when) {
        return "maker: %s worked from %d to %d, so %s can't have made anything %s"
                .formatted(maker.name(), maker.from(), maker.to(), maker.name(), when);
    }

    public Exhibit exhibit() {
        return exhibit;
    }

    public FactSheet sheet() {
        return sheet;
    }
}
