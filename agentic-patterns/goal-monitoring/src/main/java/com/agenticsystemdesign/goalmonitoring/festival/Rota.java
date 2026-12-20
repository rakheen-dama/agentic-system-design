package com.agenticsystemdesign.goalmonitoring.festival;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Who is on which shift, at one moment. Immutable, so a rota that was measured is still the same rota when it is
 * handed over. A shift that nobody has is simply not in the map: the festival knows which shifts there are.
 */
public record Rota(Festival festival, Map<String, String> volunteerByShift) {

    public Rota {
        volunteerByShift = Map.copyOf(volunteerByShift);
        volunteerByShift.keySet().forEach(festival::shift); // refuses a shift that doesn't exist
    }

    public Rota with(String shift, String volunteer) {
        Map<String, String> changed = new HashMap<>(volunteerByShift);
        changed.put(shift, volunteer);
        return new Rota(festival, changed);
    }

    public Rota without(String shift) {
        Map<String, String> changed = new HashMap<>(volunteerByShift);
        changed.remove(shift);
        return new Rota(festival, changed);
    }

    /** The volunteer on a shift, or null when nobody is. */
    public String on(String shift) {
        return volunteerByShift.get(shift);
    }

    public List<String> shiftsOf(String volunteer) {
        return festival.shiftIds().stream().filter(shift -> volunteer.equals(on(shift))).toList();
    }

    public List<String> open() {
        return festival.shiftIds().stream().filter(shift -> on(shift) == null).toList();
    }

    /** Every shift in order, with "nobody" spelled out: for people to read. */
    public Map<String, String> view() {
        Map<String, String> view = new LinkedHashMap<>();
        festival.shiftIds().forEach(shift -> view.put(shift, on(shift) == null ? "nobody" : on(shift)));
        return view;
    }
}
