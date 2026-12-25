package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.catalogue.Catalogue;
import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import com.agenticsystemdesign.dataanalystagent.desk.Calendar;
import com.agenticsystemdesign.dataanalystagent.desk.Films;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Finds out what a question asks for, and who says so. Code finds the names, the grouping and the dates. If the rest is
 * an agreed sentence, its owner has said what it means. For anything else the model names the nearest figure, and the
 * person sees the whole meaning before there is a number.
 */
@Component
public class QuestionReader {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.UK);
    private static final String NEAREST =
            "Nobody has agreed on an answer to that sentence. The nearest I have may be another question:";

    private final Catalogue catalogue;
    private final Films films;
    private final Calendar calendar;
    private final Dates dates;
    private final Wordings wordings;
    private final FigurePicker picker;
    private final Offers offers;

    public QuestionReader(Catalogue catalogue, Films films, Calendar calendar, FigurePicker picker, Offers offers) {
        this.catalogue = catalogue;
        this.films = films;
        this.calendar = calendar;
        this.dates = new Dates(calendar);
        this.wordings = new Wordings(catalogue.figures());
        this.picker = picker;
        this.offers = offers;
    }

    /** The only method that may ask the model. What it offers is saved first, and shown then. */
    public Outcome read(UUID question, String text, Sight sight, Run run) {
        Outcome outcome = understand(text, sight, run);
        if (outcome instanceof Outcome.Offered offered) {
            offers.save(question, offered.offers());
        }
        return outcome;
    }

    Outcome understand(String text, Sight sight, Run run) {
        Parts parts = parts(text, sight);
        for (String place : parts.places()) {
            if (!Place.of(Optional.of(place), sight).isSeen(sight)) {
                return new Outcome.Decline("You can't see " + place + ".");
            }
        }
        if (!parts.hasData()) {
            return new Outcome.Decline("The data covers %s to %s.".formatted(DATE.format(calendar.data().from()),
                    DATE.format(calendar.data().to())));
        }
        Optional<Wordings.Match> match = wordings.match(parts, sight);
        return match.isPresent() ? new Outcome.Agreed(Reading.of(match.get()))
                : nearest(parts, picker.pick(text, run), sight);
    }

    /** @param meant the figures that the model named; empty if its reply made no sense */
    private Outcome nearest(Parts parts, Optional<List<Figure>> meant, Sight sight) {
        if (meant.isEmpty()) {
            return offered("I can't tell which figure you mean.", List.of());
        }
        if (meant.get().isEmpty()) {
            return new Outcome.OneOff();
        }
        if (parts.nameMore()) {
            return offered("An agreed figure has one place, film, period and grouping. This names more.", List.of());
        }
        if (parts.periods().isEmpty()) {
            return new Outcome.Offered("For which dates? Please ask again, with them.", List.of());
        }
        List<Offer> nearest = meant.get().stream().flatMap(figure -> parts.meaning(figure, sight).stream())
                .map(meaning -> new Offer(UUID.randomUUID(), Optional.of(meaning),
                        parts.leavesOut(meaning.figure()))).toList();
        return nearest.isEmpty() ? offered("That figure isn't worked out by film.", nearest)
                : offered(NEAREST, nearest);
    }

    private static Outcome offered(String why, List<Offer> nearest) {
        List<Offer> offers = new ArrayList<>(nearest);
        offers.add(new Offer(UUID.randomUUID(), Optional.empty(), List.of())); // a query
        return new Outcome.Offered(why, offers);
    }

    /**
     * The person has picked an offer of this question.
     *
     * @throws AlreadyChosen if there is a choice already
     */
    public Outcome agree(UUID question, UUID offer, Sight sight) {
        return offers.claim(question, offer, sight);
    }

    /** There was no answer, and that wasn't the person's doing. */
    public void giveBack(UUID question) {
        offers.giveBack(question);
    }

    /** For a comparison: what this figure would add up, whatever else the text says. */
    public Optional<Meaning> meaning(String figure, String text, Sight sight) {
        return parts(text, sight).meaning(catalogue.figure(figure), sight);
    }

    private Parts parts(String text, Sight sight) {
        return Parts.of(text, films.titles(), sight.all(), dates);
    }
}
