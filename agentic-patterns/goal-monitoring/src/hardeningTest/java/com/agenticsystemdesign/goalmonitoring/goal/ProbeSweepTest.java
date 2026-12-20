package com.agenticsystemdesign.goalmonitoring.goal;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.goalmonitoring.festival.Festival;
import com.agenticsystemdesign.goalmonitoring.festival.Rota;
import com.agenticsystemdesign.goalmonitoring.festival.Scenarios;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** The probe against a second count, written apart from it: pairs of shifts instead of groups, and a table by hand. */
class ProbeSweepTest {

    /** Training (T till, A first aid), then the free half-days: 1 SAT-AM, 2 SAT-PM, 3 SUN-AM, 4 SUN-PM. */
    private static final Map<String, String> FACTS = Map.of("Ana", "AT123", "Ben", "T124", "Cleo", "A134", "Dev",
            "AT234", "Edie", "1234", "Farid", "T13", "Gwen", "234", "Hana", "AT23", "Ivo", "T14");

    @Test
    void noGapIsMissedAndNoneIsMadeUp() {
        GoalContract contract = GoalContract.of(Scenarios.find("weekend"));
        Festival festival = contract.festival();
        List<String> shifts = festival.shiftIds();
        Random random = new Random(1);
        for (int i = 0; i < 3_000; i++) {
            Rota rota = new Rota(festival, Map.of());
            for (String shift : shifts) {
                if (random.nextInt(10) > 0) {
                    rota = rota.with(shift, festival.volunteerNames().get(random.nextInt(9)));
                }
            }
            assertThat(RotaProbe.measure(contract, rota).gaps()).as("%s", rota.view()).hasSize(count(rota, shifts));
        }
    }

    private static int count(Rota rota, List<String> shifts) {
        int wrong = 0;
        for (int s = 0; s < 12; s++) { // three shifts in each half-day: door, till, first aid
            String name = rota.on(shifts.get(s));
            String training = List.of("", "T", "A").get(s % 3);
            wrong += name == null || !FACTS.get(name).contains(training)
                    || !FACTS.get(name).contains(String.valueOf(1 + s / 3)) ? 1 : 0;
        }
        for (String name : FACTS.keySet()) {
            int all = 0;
            for (int halfDay = 0; halfDay < 4; halfDay++) {
                int together = 0;
                for (String shift : shifts.subList(3 * halfDay, 3 * halfDay + 3)) {
                    together += name.equals(rota.on(shift)) ? 1 : 0;
                }
                wrong += together > 1 ? 1 : 0;
                all += together;
            }
            wrong += all > 2 ? 1 : 0;
        }
        return wrong;
    }
}
