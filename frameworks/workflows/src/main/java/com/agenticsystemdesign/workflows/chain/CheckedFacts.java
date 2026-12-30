package com.agenticsystemdesign.workflows.chain;

import com.agenticsystemdesign.workflows.Gate;
import com.agenticsystemdesign.workflows.Gate.Verdict.Pass;
import com.agenticsystemdesign.workflows.Gate.Verdict.Repair;
import com.agenticsystemdesign.workflows.Gate.Verdict.Stop;
import com.agenticsystemdesign.workflows.chain.Exhibit.Maker;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;
import java.util.Optional;

/** Who made it and when, and the museum's own file agrees. The gate below is the only way to get one. */
public final class CheckedFacts {

    @JsonProperty(required = true)
    private final String maker;
    @JsonProperty(required = true)
    private final int madeYear;

    private CheckedFacts(String maker, int madeYear) {
        this.maker = maker;
        this.madeYear = madeYear;
    }

    @Override
    public String toString() {
        return "Made by: " + maker + "\nMade in: " + madeYear;
    }

    /** Judges with the makers file, which neither the model nor the notes wrote. */
    static final class FactsGate extends Gate<CheckedFacts> {

        record Answer(String maker, int madeYear) { }

        @Override
        protected Verdict<CheckedFacts> read(String reply, Map<String, Object> inputs) {
            Exhibit exhibit = (Exhibit) inputs.get("exhibit");
            Optional<Answer> json = json(reply, Answer.class);
            if (json.isEmpty()) {
                return new Repair<>("The answer isn't the JSON that was asked for.");
            }
            Answer answer = json.get();
            if (answer.maker().equals("NOT_LISTED")) {
                return new Stop<>("nobody from the makers file made this: a person has to look");
            }
            Optional<Maker> maker = exhibit.makers().stream()
                    .filter(m -> m.name().equals(answer.maker())).findFirst();
            if (maker.isEmpty()) {
                return new Repair<>("maker: '" + answer.maker() + "' isn't a maker whom the notes mention.");
            }
            if (!exhibit.years().contains(answer.madeYear())) {
                return new Repair<>("madeYear: " + answer.madeYear() + " isn't in the notes.");
            }
            if (!maker.get().workedIn(answer.madeYear())) {
                return new Repair<>("maker: %s worked from %d to %d, so not in %d.".formatted(answer.maker(),
                        maker.get().from(), maker.get().to(), answer.madeYear()));
            }
            return new Pass<>(new CheckedFacts(answer.maker(), answer.madeYear()));
        }
    }
}
