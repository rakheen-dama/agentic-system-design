package com.agenticsystemdesign.workflows.route;

import com.agenticsystemdesign.workflows.Gate;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Every team that a message could be for. Empty: none, or the answer couldn't be read. */
public record Fits(@JsonProperty(required = true) Set<Team> candidates) {

    public enum Team {
        CLASS_BOOKINGS("your class bookings"), ROOM_HIRE("your room hire"),
        CENTRE_INFO("opening hours, prices and rules"), PAYMENTS("a payment");

        final String label;

        Team(String label) {
            this.label = label;
        }
    }

    static final Fits NONE = new Fits(Set.of());

    boolean only(Team team) {
        return candidates.equals(Set.of(team));
    }

    /** Written by code, so it can't promise anything. */
    String question() {
        return Arrays.stream(Team.values()).filter(team -> candidates.isEmpty() || candidates.contains(team))
                .map(team -> team.label)
                .collect(Collectors.joining(" or ", "Is this about ",
                        "? If not, please put it another way."));
    }

    /** Anything but a list of teams that exist is an empty list: then the member is asked. */
    static final class FitsGate extends Gate<Fits> {

        @Override
        protected Verdict<Fits> read(String reply, Map<String, Object> inputs) {
            return new Verdict.Pass<>(json(reply, Fits.class).orElse(NONE));
        }
    }
}
