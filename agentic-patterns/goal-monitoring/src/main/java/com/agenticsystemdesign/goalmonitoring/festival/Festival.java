package com.agenticsystemdesign.goalmonitoring.festival;

import java.util.List;
import java.util.Set;

/** The facts of a festival weekend: its shifts and its volunteers, both in a fixed order. Nothing here can change. */
public record Festival(List<Shift> shifts, List<Volunteer> volunteers) {

    public enum Post { DOOR, TILL, AID }

    /** @param halfDay such as {@code SAT-AM}; two shifts in one half-day are at the same time */
    public record Shift(String halfDay, Post post) {

        public String id() {
            return halfDay + "-" + post;
        }
    }

    /** @param training the posts that need training and that this volunteer may work at; a door needs none */
    public record Volunteer(String name, Set<Post> training, Set<String> freeHalfDays) {

        public Volunteer {
            training = Set.copyOf(training);
            freeHalfDays = Set.copyOf(freeHalfDays);
        }

        public boolean canDo(Shift shift) {
            return freeHalfDays.contains(shift.halfDay())
                    && (shift.post() == Post.DOOR || training.contains(shift.post()));
        }
    }

    public Festival {
        shifts = List.copyOf(shifts);
        volunteers = List.copyOf(volunteers);
    }

    public List<String> shiftIds() {
        return shifts.stream().map(Shift::id).toList();
    }

    public List<String> volunteerNames() {
        return volunteers.stream().map(Volunteer::name).toList();
    }

    public Shift shift(String id) {
        return shifts.stream().filter(s -> s.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no shift " + id));
    }

    /** Everyone who is free then and trained for it, whatever else they already do. */
    public List<String> whoCanDo(Shift shift) {
        return volunteers.stream().filter(v -> v.canDo(shift)).map(Volunteer::name).toList();
    }
}
