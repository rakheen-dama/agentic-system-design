package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.desk.Cinema;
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
}
