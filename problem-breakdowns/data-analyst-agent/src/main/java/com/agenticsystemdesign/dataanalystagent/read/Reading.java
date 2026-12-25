package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import java.util.List;
import java.util.Optional;

/**
 * What a question asks for: every word explained, or clicked away by a person. Only {@link QuestionReader} makes one,
 * so whoever holds a reading knows that no word was dropped in silence.
 */
public final class Reading {

    private final Figure figure;
    private final Place place;
    private final Optional<String> film;
    private final Split split;
    private final Period period;
    private final List<String> ignored;

    private Reading(Figure figure, Place place, Optional<String> film, Split split, Period period,
                    List<String> ignored) {
        this.figure = figure;
        this.place = place;
        this.film = film;
        this.split = split;
        this.period = period;
        this.ignored = List.copyOf(ignored);
    }

    static Reading of(Figure figure, Place place, Optional<String> film, Split split, Period period,
                      List<String> ignored) {
        return new Reading(figure, place, film, split, period, ignored);
    }

    public Figure figure() {
        return figure;
    }

    public Place place() {
        return place;
    }

    public Optional<String> film() {
        return film;
    }

    public Split split() {
        return split;
    }

    public Period period() {
        return period;
    }

    /** The words that a person chose to leave out. Every answer names them. */
    public List<String> ignored() {
        return ignored;
    }
}
