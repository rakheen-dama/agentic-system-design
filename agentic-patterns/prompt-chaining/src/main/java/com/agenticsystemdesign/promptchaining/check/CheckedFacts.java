package com.agenticsystemdesign.promptchaining.check;

import com.agenticsystemdesign.promptchaining.check.Outcome.NoAnswer;
import com.agenticsystemdesign.promptchaining.check.Outcome.Passed;
import com.agenticsystemdesign.promptchaining.check.Outcome.Refused;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.exhibit.Maker;
import com.agenticsystemdesign.promptchaining.exhibit.MakersFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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

        Optional<Maker> maker = makers.mentionedIn(exhibit.notes()).stream()
                .filter(mentioned -> mentioned.name().equals(sheet.maker())).findFirst();
        // An invented year says nothing about the maker, so then the notes' own years count.
        List<Integer> possibleYears = yearIsInNotes ? List.of(sheet.madeYear()) : years;
        if (maker.isEmpty()) {
            problems.add("maker: %s isn't one of the file's makers whom the notes mention".formatted(sheet.maker()));
        } else if (possibleYears.stream().noneMatch(maker.get()::workedIn)) {
            String when = yearIsInNotes ? "in " + sheet.madeYear() : "in any of those years";
            problems.add("maker: %s worked from %d to %d, so %s can't have made anything %s".formatted(sheet.maker(),
                    maker.get().from(), maker.get().to(), sheet.maker(), when));
        }
        return problems.isEmpty() ? new Passed<>(new CheckedFacts(exhibit, sheet)) : new Refused<>(problems);
    }

    public Exhibit exhibit() {
        return exhibit;
    }

    public FactSheet sheet() {
        return sheet;
    }
}
