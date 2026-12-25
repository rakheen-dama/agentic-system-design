package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.desk.Cinema;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import java.util.List;
import java.util.Optional;

/**
 * @param named   the cinema or region in the question
 * @param cinemas the ones that will be summed: every cinema that this person can see, if the question names none
 */
public record Place(Optional<String> named, List<Cinema> cinemas) {

    public Place {
        cinemas = List.copyOf(cinemas);
    }

    /** What a name, or no name, means for somebody with this sight. */
    static Place of(Optional<String> named, Sight sight) {
        return new Place(named, named.map(name -> Names.cinemas(name, sight.all())).orElse(sight.seen()));
    }

    /** £0.00 for a cinema that this person can't see would look like an answer. */
    boolean isSeen(Sight sight) {
        return sight.seen().containsAll(cinemas);
    }
}
