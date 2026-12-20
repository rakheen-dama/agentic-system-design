package com.agenticsystemdesign.goalmonitoring.goal;

import com.agenticsystemdesign.goalmonitoring.festival.Festival;
import com.agenticsystemdesign.goalmonitoring.festival.Festival.Shift;
import com.agenticsystemdesign.goalmonitoring.festival.Festival.Volunteer;
import com.agenticsystemdesign.goalmonitoring.festival.Rota;
import com.agenticsystemdesign.goalmonitoring.goal.Gap.Kind;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Measures how far a rota is from the goal. It gets the contract and the rota, and has no parameter for anything the
 * agent said. It also checks what the agent's tools already refuse: the tools belong to the agent's side, and a proof
 * must not depend on them.
 */
public final class RotaProbe {

    private final GoalContract contract;
    private final Festival festival;
    private final Rota rota;
    private final Map<Gap, String> gaps = new LinkedHashMap<>();

    private RotaProbe(GoalContract contract, Rota rota) {
        this.contract = contract;
        this.festival = contract.festival(); // the shifts come from the goal: leaving one out of a rota cancels nothing
        this.rota = rota;
    }

    public static Measurement measure(GoalContract contract, Rota rota) {
        RotaProbe probe = new RotaProbe(contract, rota);
        contract.festival().shifts().forEach(probe::checkShift);
        contract.festival().volunteers().forEach(probe::checkVolunteer);
        return new Measurement(rota, probe.gaps, contract.brokenBy(rota));
    }

    private void checkShift(Shift shift) {
        String volunteer = rota.on(shift.id());
        if (volunteer == null) {
            found(Kind.EMPTY, shift.id(), "%s has nobody.".formatted(shift.id()),
                    sentence(whoIsFree(List.of(shift))));
        } else if (!festival.whoCanDo(shift).contains(volunteer)) {
            found(Kind.UNSUITABLE, shift.id() + " " + volunteer,
                    "%s has %s, who can't do it.".formatted(shift.id(), volunteer), sentence(whoIsFree(List.of(shift))));
        }
    }

    private void checkVolunteer(Volunteer volunteer) {
        String name = volunteer.name();
        List<Shift> theirs = shiftsOf(name);
        // By half-day, in the festival's order.
        theirs.stream().collect(Collectors.groupingBy(Shift::halfDay, LinkedHashMap::new, Collectors.toList()))
                .forEach((halfDay, together) -> {
                    if (together.size() > 1) {
                        found(Kind.DOUBLE_BOOKED, name + " " + halfDay, "%s is in %d places at once: %s."
                                .formatted(name, together.size(), ids(together)), whoIsFree(together));
                    }
                });
        if (theirs.size() > contract.maxShifts()) {
            found(Kind.OVERLOADED, name, "%s has %d shifts, at most %d allowed: %s."
                    .formatted(name, theirs.size(), contract.maxShifts(), ids(theirs)), whoIsFree(theirs));
        }
    }

    private void found(Kind kind, String subject, String problem, String options) {
        gaps.put(new Gap(kind, subject), options.isEmpty() ? problem : problem + " " + options + ".");
    }

    /** One entry per shift, and none for a promised one: it belongs to one volunteer, whoever has it now. */
    private String whoIsFree(List<Shift> shifts) {
        return shifts.stream().filter(shift -> !contract.promises().containsKey(shift.id())).map(this::whoIsFree)
                .collect(Collectors.joining("; "));
    }

    /** One move, looked up: who can do the shift, is free in that half-day and has room. Not a plan. */
    private String whoIsFree(Shift shift) {
        String free = festival.whoCanDo(shift).stream()
                .filter(name -> shiftsOf(name).size() < contract.maxShifts())
                .filter(name -> shiftsOf(name).stream().noneMatch(s -> s.halfDay().equals(shift.halfDay())))
                .collect(Collectors.joining(", "));
        return free.isEmpty() ? "nobody free can take " + shift.id() : shift.id() + " could go to " + free;
    }

    private List<Shift> shiftsOf(String volunteer) {
        return festival.shifts().stream().filter(shift -> volunteer.equals(rota.on(shift.id()))).toList();
    }

    private static String ids(List<Shift> shifts) {
        return shifts.stream().map(Shift::id).collect(Collectors.joining(", "));
    }

    private static String sentence(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
