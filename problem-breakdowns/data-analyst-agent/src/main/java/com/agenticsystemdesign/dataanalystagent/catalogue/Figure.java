package com.agenticsystemdesign.dataanalystagent.catalogue;

import java.util.List;
import java.util.Optional;

/**
 * A figure the company has agreed on: what it adds up, whose it is, and the sentences that ask for it.
 *
 * @param says    what it means, in the words that the model reads
 * @param meaning the same for a person, with what else there is to know
 * @param per     the sum it is divided by, for an average
 * @param byFilm  whether it can be told for one film
 * @param asked   whole sentences: the owner has agreed that whoever says one of them wants this figure
 */
public record Figure(String name, int version, String owner, String says, String meaning, Unit unit, List<Part> add,
                     List<Part> subtract, Optional<Part> per, boolean byFilm, List<String> asked) {

    public enum Unit { POUNDS, COUNT }
}
