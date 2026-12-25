package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.catalogue.Catalogue;
import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import com.agenticsystemdesign.dataanalystagent.desk.Cinema;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * What was offered, and what was picked. A click names a row that was saved before it was shown and that nobody can
 * change, so neither tomorrow's "yesterday" nor a new parser moves what somebody agreed to.
 */
@Component
class Offers {

    /** The offer that whoever asked has picked. Only {@link #claim} makes one, from the saved row. */
    static final class Claimed {

        final Meaning meaning;
        final Agreement.Asker asker;

        private Claimed(Meaning meaning, Agreement.Asker asker) {
            this.meaning = meaning;
            this.asker = asker;
        }
    }

    private record Saved(String place, List<Integer> cinemas, String film, Split split, LocalDate from,
                         LocalDate to) { }

    private final JdbcClient records;
    private final JsonMapper json;
    private final Catalogue catalogue;

    Offers(JdbcClient records, JsonMapper json, Catalogue catalogue) {
        this.records = records;
        this.json = json;
        this.catalogue = catalogue;
    }

    void save(UUID question, List<Offer> offers) {
        for (Offer offer : offers) {
            Optional<Figure> figure = offer.meaning().map(Meaning::figure);
            records.sql("INSERT INTO desk.offers VALUES (?, ?, ?, ?, ?, ?::jsonb, ?)").params(offer.id(), question,
                    offers.indexOf(offer) + 1, figure.map(Figure::name).orElse(null),
                    figure.map(Figure::version).orElse(null), offer.meaning().map(this::saved).orElse(null),
                    offer.leavesOut().toArray(String[]::new)).update();
        }
    }

    private String saved(Meaning meaning) {
        return json.writeValueAsString(new Saved(meaning.place().named().orElse(null), numbers(meaning.place()),
                meaning.film().orElse(null), meaning.split(), meaning.period().from(), meaning.period().to()));
    }

    private static List<Integer> numbers(Place place) {
        return place.cinemas().stream().map(Cinema::id).sorted().toList();
    }

    /**
     * One question, one choice: of two clicks at once, one finds a row to update.
     *
     * @param sight what the person sees now, who has to be the one that asked
     * @throws AlreadyChosen if the question has its choice, or never had this offer
     */
    Outcome claim(UUID question, UUID offer, Sight sight) {
        return records.sql("""
                UPDATE desk.questions q SET chosen = o.id FROM desk.offers o
                WHERE q.id = ? AND q.chosen IS NULL AND o.id = ? AND o.question_id = q.id
                RETURNING q.person, q.question, o.*""").params(question, offer)
                .query((row, number) -> claimed(row, offer, sight)).optional().orElseThrow(AlreadyChosen::new);
    }

    private Outcome claimed(ResultSet row, UUID offer, Sight sight) throws SQLException {
        String name = row.getString("figure");
        if (name == null) {
            return new Outcome.OneOff();
        }
        int version = row.getInt("version");
        Saved saved = json.readValue(row.getString("meaning"), Saved.class);
        Optional<Figure> figure = catalogue.figures().stream()
                .filter(one -> one.name().equals(name) && one.version() == version).findFirst();
        Place place = Place.of(Optional.ofNullable(saved.place()), sight);
        if (figure.isEmpty() || !place.isSeen(sight) || !numbers(place).equals(saved.cinemas())) {
            return new Outcome.Decline("That offer is out of date. Please ask again."); // it would add up something else
        }
        List<String> leavesOut = List.of((String[]) row.getArray("leaves_out").getArray());
        Meaning meaning = new Meaning(figure.get(), place, Optional.ofNullable(saved.film()), saved.split(),
                new Period(saved.from(), saved.to()));
        return new Outcome.Agreed(Reading.of(new Claimed(meaning,
                new Agreement.Asker(offer, row.getString("person"), row.getString("question"), leavesOut))));
    }

    /** After an outage: the person can pick again. Postgres refuses it once there is an official result. */
    void giveBack(UUID question) {
        records.sql("UPDATE desk.questions SET chosen = NULL WHERE id = ?").param(question).update();
    }
}
