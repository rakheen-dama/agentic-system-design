package com.agenticsystemdesign.goalmonitoring.festival;

import static com.agenticsystemdesign.goalmonitoring.festival.Festival.Post.AID;
import static com.agenticsystemdesign.goalmonitoring.festival.Festival.Post.TILL;

import com.agenticsystemdesign.goalmonitoring.festival.Festival.Post;
import com.agenticsystemdesign.goalmonitoring.festival.Festival.Shift;
import com.agenticsystemdesign.goalmonitoring.festival.Festival.Volunteer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The fictional Brackenford Book Festival, in two versions. {@code weekend} can be finished in many ways from each of
 * its starts. {@code promised} can't be finished at all: with Cleo and Dev promised to the door and the till on Sunday
 * afternoon, nobody is left who can do first aid then. The agent isn't told, and it can't see it at a glance.
 */
public final class Scenarios {

    /**
     * @param promises shifts that must keep their volunteer, whatever else changes
     * @param starts   half-filled rotas to begin from, by name
     */
    public record Scenario(String id, Festival festival, Map<String, String> promises, Map<String, Rota> starts) {

        public Rota start(String name) {
            if (name == null || !starts.containsKey(name)) {
                throw new IllegalArgumentException("start must be one of " + starts.keySet() + " for " + id);
            }
            return starts.get(name);
        }
    }

    public static final Festival BRACKENFORD = new Festival(
            Stream.of("SAT-AM", "SAT-PM", "SUN-AM", "SUN-PM")
                    .flatMap(halfDay -> Stream.of(Post.values()).map(post -> new Shift(halfDay, post))).toList(),
            List.of(new Volunteer("Ana", Set.of(AID, TILL), Set.of("SAT-AM", "SAT-PM", "SUN-AM")),
                    new Volunteer("Ben", Set.of(TILL), Set.of("SAT-AM", "SAT-PM", "SUN-PM")),
                    new Volunteer("Cleo", Set.of(AID), Set.of("SAT-AM", "SUN-AM", "SUN-PM")),
                    new Volunteer("Dev", Set.of(AID, TILL), Set.of("SAT-PM", "SUN-AM", "SUN-PM")),
                    new Volunteer("Edie", Set.of(), Set.of("SAT-AM", "SAT-PM", "SUN-AM", "SUN-PM")),
                    new Volunteer("Farid", Set.of(TILL), Set.of("SAT-AM", "SUN-AM")),
                    new Volunteer("Gwen", Set.of(), Set.of("SAT-PM", "SUN-AM", "SUN-PM")),
                    new Volunteer("Hana", Set.of(AID, TILL), Set.of("SAT-PM", "SUN-AM")),
                    new Volunteer("Ivo", Set.of(TILL), Set.of("SAT-AM", "SUN-PM"))));

    /** One line per start: the volunteers for DOOR, TILL and AID of each half-day, "-" for nobody. */
    private static final Scenario WEEKEND = scenario("weekend", Map.of(), List.of(
            "A: Edie Ana Cleo | - Ben - | Dev Farid - | - - -",
            "B: - Farid - | - Dev - | Edie Farid - | Dev Ben -",
            "C: - Farid Cleo | - Dev Ana | - - Dev | - - Cleo",
            "D: - - Cleo | - - Dev | - Farid Ana | Cleo Ben -"));

    private static final Scenario PROMISED = scenario("promised",
            Map.of("SUN-PM-DOOR", "Cleo", "SUN-PM-TILL", "Dev"), List.of(
                    "A: Ben Farid - | Gwen Ben - | - - - | Cleo Dev -",
                    "B: Ben Farid Ana | Edie Hana Dev | Farid Hana Cleo | Cleo Dev -"));

    private Scenarios() { }

    public static List<Scenario> all() {
        return List.of(WEEKEND, PROMISED);
    }

    public static Scenario find(String id) {
        return all().stream().filter(s -> s.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("scenario must be weekend or promised"));
    }

    private static Scenario scenario(String id, Map<String, String> promises, List<String> lines) {
        Map<String, Rota> starts = new LinkedHashMap<>();
        lines.forEach(line -> starts.put(line.substring(0, 1), rota(line.substring(3))));
        return new Scenario(id, BRACKENFORD, promises, starts);
    }

    /** Reads one such line, in the festival's shift order. */
    public static Rota rota(String line) {
        List<String> names = Stream.of(line.split("[ |]+")).toList();
        List<String> shifts = BRACKENFORD.shiftIds();
        Rota rota = new Rota(BRACKENFORD, Map.of());
        for (int i = 0; i < shifts.size(); i++) {
            rota = names.get(i).equals("-") ? rota : rota.with(shifts.get(i), names.get(i));
        }
        return rota;
    }
}
