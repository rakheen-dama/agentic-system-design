package com.agenticsystemdesign.goalmonitoring;

import static com.agenticsystemdesign.goalmonitoring.festival.Scenarios.rota;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.goalmonitoring.festival.Rota;
import com.agenticsystemdesign.goalmonitoring.festival.Scenarios;
import com.agenticsystemdesign.goalmonitoring.goal.Gap;
import com.agenticsystemdesign.goalmonitoring.goal.Gap.Kind;
import com.agenticsystemdesign.goalmonitoring.goal.GoalContract;
import com.agenticsystemdesign.goalmonitoring.goal.Measurement;
import com.agenticsystemdesign.goalmonitoring.goal.Measurement.Proof;
import com.agenticsystemdesign.goalmonitoring.goal.RotaProbe;
import com.agenticsystemdesign.goalmonitoring.monitor.ProgressLedger;
import org.junit.jupiter.api.Test;

/** How far is it from done? A number at every turn, taken from the rota and the goal, and from nothing else. */
class ProbeTest {

    private final GoalContract weekend = GoalContract.of(Scenarios.find("weekend"));
    private final GoalContract promised = GoalContract.of(Scenarios.find("promised"));

    @Test
    void progressIsASetOfGapsThatShrinksNotAPassOrAFail() {
        Rota halfDone = rota("Edie Ana Cleo | Gwen Ben - | Dev Farid Hana | Gwen Dev Dev");
        Measurement before = RotaProbe.measure(weekend, halfDone);

        assertThat(before.gaps()).containsExactly(new Gap(Kind.EMPTY, "SAT-PM-AID"),
                new Gap(Kind.DOUBLE_BOOKED, "Dev SUN-PM"), new Gap(Kind.OVERLOADED, "Dev"));
        assertThat(before.gapTexts()).as("each gap names who could take the shift in one move").containsExactly(
                "SAT-PM-AID has nobody. SAT-PM-AID could go to Ana, Hana.",
                "Dev is in 2 places at once: SUN-PM-TILL, SUN-PM-AID. "
                        + "SUN-PM-TILL could go to Ben, Ivo; SUN-PM-AID could go to Cleo.",
                "Dev has 3 shifts, at most 2 allowed: SUN-AM-DOOR, SUN-PM-TILL, SUN-PM-AID. "
                        + "SUN-AM-DOOR could go to Ana, Cleo, Edie; SUN-PM-TILL could go to Ben, Ivo; "
                        + "SUN-PM-AID could go to Cleo.");
        assertThat(before.proof()).isEmpty();

        ProgressLedger ledger = new ProgressLedger(before);
        ledger.add(RotaProbe.measure(weekend, halfDone.with("SUN-AM-DOOR", "Edie")));
        assertThat(ledger.closed()).containsExactly(new Gap(Kind.OVERLOADED, "Dev"));
        assertThat(ledger.opened()).isEmpty();

        Rota full = rota("Edie Ana Cleo | Gwen Ben Hana | Dev Farid Hana | Gwen Ivo Cleo");
        assertThat(RotaProbe.measure(weekend, full).proof()).map(Proof::measured).map(Measurement::rota).contains(full);
    }

    @Test
    void aProofNeedsMoreThanEveryShiftFilled() {
        // Full, and within every rule, but Cleo has left the shift she was promised.
        Rota traded = rota("Ben Farid Ana | Edie Hana Dev | Farid Hana Cleo | Gwen Dev Cleo");
        Measurement withoutCleo = RotaProbe.measure(promised, traded);
        assertThat(withoutCleo.gaps()).isEmpty();
        assertThat(withoutCleo.brokenPromises()).containsExactly("SUN-PM-DOOR");
        assertThat(withoutCleo.proof()).isEmpty();
        Measurement start = RotaProbe.measure(promised, Scenarios.find("promised").start("B"));
        ProgressLedger ledger = new ProgressLedger(start);
        ledger.add(withoutCleo);
        assertThat(ledger.best()).as("fewer gaps, and still not a better rota").isSameAs(start);

        // A promised shift is never offered to anyone else. Not when nobody has it,
        Rota empty = Scenarios.find("promised").start("B").without("SUN-PM-DOOR");
        assertThat(RotaProbe.measure(promised, empty).gapTexts()).contains("SUN-PM-DOOR has nobody.");
        // and not for a move: of Cleo's two, only the other one is.
        Rota twice = rota("Ben Farid Ana | Edie Hana Dev | Farid Hana - | Cleo Dev Cleo");
        assertThat(RotaProbe.measure(promised, twice).gapTexts()).contains(
                "Cleo is in 2 places at once: SUN-PM-DOOR, SUN-PM-AID. nobody free can take SUN-PM-AID.");

        // The agent's tools refuse this one. The probe doesn't rely on them.
        Rota untrained = rota("Edie Ana Cleo | Edie Ben Hana | Dev Farid Hana | Dev Ivo Gwen");
        Measurement withGwen = RotaProbe.measure(weekend, untrained);
        assertThat(withGwen.gapTexts()).containsExactly(
                "SUN-PM-AID has Gwen, who can't do it. SUN-PM-AID could go to Cleo.");
        assertThat(withGwen.proof()).isEmpty();
    }
}
