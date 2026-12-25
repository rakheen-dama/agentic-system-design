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
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * Turns a question into a {@link Reading}, or asks back. Code finds the names, the grouping and the dates; the model
 * may name the figure, and nothing else. Then every word that is left has to be explained.
 */
@Component
public class QuestionReader {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.UK);

    private final Catalogue catalogue;
    private final Films films;
    private final Calendar calendar;
    private final Dates dates;
    private final WordRule rule;
    private final FigurePicker picker;

    public QuestionReader(Catalogue catalogue, Films films, Calendar calendar, FigurePicker picker) {
        this.catalogue = catalogue;
        this.films = films;
        this.calendar = calendar;
        this.dates = new Dates(calendar);
        this.rule = new WordRule(catalogue.harmless());
        this.picker = picker;
    }

    /** Calls the model, unless the question uses one figure's own name. {@code choose} never does. */
    public Outcome read(String question, Sight sight, Run run) {
        Parts parts = Parts.of(question, films.titles(), sight.all(), dates);
        Optional<String> hidden = hiddenPlace(parts, sight);
        if (hidden.isPresent()) {
            return cannotSee(hidden.get());
        }
        List<Figure> named = catalogue.figures().stream().filter(figure -> isNamed(figure, question)).toList();
        Optional<List<Figure>> meant = named.size() == 1 ? Optional.of(named) : picker.pick(question, run);
        if (meant.isEmpty()) {
            return ask("I can't tell which figure you mean.", parts, List.of());
        }
        return switch (meant.get().size()) {
            case 0 -> new Outcome.OneOff();
            case 1 -> check(parts, meant.get().getFirst(), Optional.empty(), sight);
            default -> ask("This can mean more than one figure.", parts, meant.get());
        };
    }

    public Outcome choose(String question, Option.Agreed choice, Sight sight) {
        Parts parts = Parts.of(question, films.titles(), sight.all(), dates);
        Optional<String> hidden = hiddenPlace(parts, sight);
        return hidden.isPresent() ? cannotSee(hidden.get())
                : check(parts, catalogue.figure(choice.figure()), Optional.of(choice.ignoring()), sight);
    }

    /** @param dates in the person's words, such as "last week". They are read as the end of the question */
    public Outcome choose(String question, Option.Agreed choice, String dates, Sight sight) {
        return choose(withDates(question, dates), choice, sight);
    }

    /** The question as it is read from now on. */
    public static String withDates(String question, String dates) {
        return question + Found.GAP + dates;
    }

    /**
     * The rules, in order. Whatever gets past them has no word that nobody answers for.
     *
     * @param ignoring the words that a person clicked away when choosing this figure; empty if nobody chose it
     */
    private Outcome check(Parts parts, Figure figure, Optional<List<String>> ignoring, Sight sight) {
        List<String> unexplained = rule.unexplained(parts.words(), figure);
        if (!ignoring.orElse(List.of()).containsAll(unexplained)) {
            return ask("No agreed figure covers '%s'.".formatted(String.join("', '", unexplained)), parts,
                    meanings(figure, unexplained));
        }
        if (ignoring.isEmpty() && !rule.tells(parts.words(), figure)) {
            return ask("The question doesn't say which figure it wants.", parts, List.of(figure));
        }
        if (parts.twoOfSomething()) {
            return ask("An agreed figure has one place, film, period and grouping. This names more.", parts, List.of());
        }
        if (parts.periods().isEmpty()) {
            return new Outcome.Ask("For which dates?", true, List.of(new Option.Agreed(figure.name(), unexplained)));
        }
        Optional<Period> period = dates.covered(parts.periods().iterator().next());
        if (period.isEmpty()) {
            return new Outcome.Decline("The data covers %s to %s.".formatted(DATE.format(calendar.data().from()),
                    DATE.format(calendar.data().to())));
        }
        Split split = parts.splits().stream().findFirst().orElse(Split.NONE);
        Optional<String> film = parts.films().stream().findFirst();
        if (!figure.byFilm() && (split == Split.FILM || film.isPresent())) {
            return ask("This figure isn't worked out by film: " + figure.says() + ".", parts, List.of());
        }
        return new Outcome.Read(Reading.of(figure, place(parts, sight), film, split, period.get(), unexplained));
    }

    /** The figure itself, then those that an unclear word such as "revenue" can mean. */
    private List<Figure> meanings(Figure figure, List<String> unexplained) {
        Stream<Figure> others = unexplained.stream()
                .flatMap(word -> catalogue.unclear().getOrDefault(word, List.of()).stream()).map(catalogue::figure);
        return Stream.concat(Stream.of(figure), others).distinct().toList();
    }

    private Outcome ask(String why, Parts parts, List<Figure> figures) {
        List<Option> options = new ArrayList<>();
        figures.forEach(figure ->
                options.add(new Option.Agreed(figure.name(), rule.unexplained(parts.words(), figure))));
        options.add(new Option.WriteQuery());
        return new Outcome.Ask(why, false, options);
    }

    private static boolean isNamed(Figure figure, String question) {
        String text = question.toLowerCase(Locale.ROOT);
        return figure.called().stream().anyMatch(phrase -> text.matches("(?s).*\\b" + phrase + "\\b.*"));
    }

    private static Place place(Parts parts, Sight sight) {
        Optional<String> named = parts.places().stream().findFirst();
        return new Place(named, named.map(name -> Names.cinemas(name, sight.all())).orElse(sight.seen()));
    }

    /** £0.00 for a cinema that this person can't see would look like an answer. */
    private static Optional<String> hiddenPlace(Parts parts, Sight sight) {
        return parts.places().stream()
                .filter(place -> !sight.seen().containsAll(Names.cinemas(place, sight.all()))).findFirst();
    }

    private static Outcome cannotSee(String place) {
        return new Outcome.Decline("You can't see " + place + ".");
    }
}
