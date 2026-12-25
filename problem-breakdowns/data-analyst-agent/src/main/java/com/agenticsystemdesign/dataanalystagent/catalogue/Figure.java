package com.agenticsystemdesign.dataanalystagent.catalogue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A figure the company has agreed on: what it adds up, whose it is, and the words that ask for it.
 *
 * @param per      the sum it is divided by, for an average
 * @param byFilm   whether it can be told for one film
 * @param called   its own phrases: one of them in a question names it, without a model
 * @param tells    a question for this figure holds at least one of these words
 * @param also     words that it explains, and that don't tell it from others
 * @param onlyWith words that count as its own only beside one of the others: "drinks" alone is half of the snacks
 */
public record Figure(String name, int version, String owner, String says, Unit unit, List<Part> add,
                     List<Part> subtract, Optional<Part> per, boolean byFilm, List<String> called, Set<String> tells,
                     Set<String> also, Map<String, Set<String>> onlyWith) {

    public enum Unit { POUNDS, COUNT }
}
