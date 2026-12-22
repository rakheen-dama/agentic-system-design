package com.agenticsystemdesign.a2a;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.a2a.desk.lunch.LunchOrder;
import com.agenticsystemdesign.a2a.desk.lunch.OfferCheck;
import com.agenticsystemdesign.a2a.desk.lunch.OfferCheck.Verdict;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.a2aproject.sdk.spec.Artifact;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.Part;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatus;
import org.a2aproject.sdk.spec.TextPart;
import org.junit.jupiter.api.Test;

/** "Completed" is what the other agent thinks of its own work. */
class OfferCheckTest {

    private static final LunchOrder ORDER = new LunchOrder(LocalDate.parse("2027-03-19"), 40, 6, true);

    /** On 12 March the kitchen has no chickpeas: it cooks something else, truthfully, and calls the task completed. */
    @Test
    void completedIsNotTheSameAsWhatWasAsked() {
        try (TwoHouses houses = new TwoHouses().openDesk()) {
            assertThat(houses.lunch(TwoHouses.FRIDAY_12 + ", \"trusting\": true").kind()).isEqualTo("ARRANGED");

            houses.reset();
            TwoHouses.Answer checked = houses.lunch(TwoHouses.FRIDAY_12);
            assertThat(checked.kind()).isEqualTo("NOT_MET");
            assertThat(checked.reasons()).containsExactly("main: 0 of 6 vegan portions");
            assertThat(checked.text()).contains("main: 0 of 6 vegan portions").contains("(H-");
            assertThat(houses.holds()).as("the place it holds all the same").hasSize(1);

            houses.reset();
            TwoHouses.Answer met = houses.lunch(TwoHouses.FRIDAY_19);
            assertThat(met.kind()).isEqualTo("ARRANGED");
            assertThat(met.text()).contains("Chickpea and spinach curry (4)");
        }
    }

    /** One offer per rule, each broken in one thing, and each with exactly its reason. */
    @Test
    void whatTheCheckDoesNotUnderstandItRefuses() {
        assertThat(OfferCheck.check(ORDER, offering(offer -> { }))).isInstanceOf(Verdict.Met.class);
        Verdict shown = OfferCheck.check(ORDER, offering(offer -> lines(offer).getFirst()
                .put("dish", "Soup\u001b[2J\n" + "!".repeat(200))));
        Verdict held = OfferCheck.check(ORDER, offering(offer -> {
            offer.put("hold", "H-1\u001b]0;pwned\u0007" + "!".repeat(200));
            offer.put("guests", 41.0);
        }));
        assertThat(held).isInstanceOfSatisfying(Verdict.Unmet.class, unmet ->
                assertThat(unmet.hold()).as("the hold's reference, fit to show").startsWith("H-1 ]0;pwned").hasSize(80));
        assertThat(shown).as("the partner's words, fit to show").isInstanceOfSatisfying(Verdict.Met.class, met ->
                assertThat(met.offer().lines().getFirst().dish()).startsWith("Soup [2J !").hasSize(80));

        assertUnmet(offer -> offer.put("date", "2027-03-20"), "it is for 2027-03-20, not 2027-03-19");
        assertUnmet(offer -> offer.put("guests", 30.0), "it is for 30 guests, not 40");
        assertUnmet(offer -> lines(offer).removeLast(), "dessert: 0 of 40 portions", "dessert: 0 of 6 vegan portions");
        assertUnmet(offer -> lines(offer).add(line("cheese", "Cheddar", 1.0, false, "milk")), "unknown course cheese");
        assertUnmet(offer -> lines(offer).get(1).put("portions", 33.0), "main: 39 of 40 portions");
        assertUnmet(offer -> lines(offer).get(2).put("vegan", false), "main: 0 of 6 vegan portions");
        assertUnmet(offer -> lines(offer).get(1).put("contains", List.of("nuts")), "Chicken pie contains nuts");
        assertUnmet(offer -> lines(offer).get(1).put("contains", List.of("walnuts")),
                "Chicken pie contains walnuts, a word the card doesn't document");
        assertUnmet(offer -> lines(offer).get(1).put("contains", List.of("Nuts")),
                "Chicken pie contains Nuts, a word the card doesn't document");
        assertUnmet(offer -> lines(offer).get(2).put("contains", List.of("milk")),
                "Chickpea curry is called vegan but contains milk");

        assertUnmet(offer -> offer.put("price", 400.0), "unknown field price");
        assertUnmet(offer -> lines(offer).getFirst().put("surcharge", 1.0), "unknown field surcharge");
        for (Object portions : new Object[] {-5.0, 0.0, 39.5, 1_001.0, Double.NaN, 1e300}) {
            assertUnmet(offer -> lines(offer).getFirst().put("portions", portions),
                    "portions isn't a whole number from 1 to 1000");
        }
        assertUnmet(offer -> lines(offer).getFirst().put("portions", "40"),
                "portions is missing or isn't what the card documents");
        assertUnmet(offer -> lines(offer).getFirst().put("vegan", "yes"),
                "vegan is missing or isn't what the card documents");
        assertUnmet(offer -> lines(offer).getFirst().remove("contains"),
                "contains is missing or isn't what the card documents");
        assertUnmet(offer -> offer.remove("hold"), "hold is missing or isn't what the card documents");
        assertUnmet(offer -> lines(offer).addAll(Collections.nCopies(10, line("main", "Peas", 1.0, true))),
                "the offer has more than 12 lines");

        Task good = offering(offer -> { });
        assertThat(unmet(Task.builder(good).status(new TaskStatus(TaskState.TASK_STATE_FAILED)).build()))
                .containsExactly("the task isn't completed");
        Artifact artifact = good.artifacts().getFirst();
        for (List<Artifact> results : List.of(List.<Artifact>of(), List.of(artifact, artifact),
                List.of(artifact(List.of(new TextPart("Lunch for 40, as you asked")))),
                List.of(artifact(List.of(artifact.parts().getFirst(), new TextPart("and 10 % service")))))) {
            assertThat(unmet(Task.builder(good).artifacts(results).build()))
                    .containsExactly("its result isn't one offer");
        }
    }

    private static void assertUnmet(Consumer<Map<String, Object>> change, String... reasons) {
        assertThat(unmet(offering(change))).containsExactly(reasons);
    }

    private static List<String> unmet(Task task) {
        assertThat(OfferCheck.check(ORDER, task)).isInstanceOf(Verdict.Unmet.class);
        return ((Verdict.Unmet) OfferCheck.check(ORDER, task)).reasons();
    }

    /** A completed task with an offer that meets the order, after {@code change}. */
    private static Task offering(Consumer<Map<String, Object>> change) {
        Map<String, Object> offer = new HashMap<>(Map.of("date", "2027-03-19", "guests", 40.0, "hold", "H-1"));
        offer.put("lines", new ArrayList<>(List.of(line("starter", "Tomato soup", 40.0, true, "celery"),
                line("main", "Chicken pie", 34.0, false, "gluten", "milk"),
                line("main", "Chickpea curry", 6.0, true, "mustard"), line("dessert", "Pears", 40.0, true))));
        change.accept(offer);
        return Task.builder().id("t").contextId("c").status(new TaskStatus(TaskState.TASK_STATE_COMPLETED))
                .artifacts(List.of(artifact(List.of(new DataPart(offer))))).build();
    }

    private static Artifact artifact(List<Part<?>> parts) {
        return Artifact.builder().artifactId("a").parts(parts).build();
    }

    private static Map<String, Object> line(String course, String dish, Object portions, boolean vegan,
                                            String... contains) {
        return new HashMap<>(Map.of("course", course, "dish", dish, "portions", portions, "vegan", vegan,
                "contains", List.of(contains)));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> lines(Map<String, Object> offer) {
        return (List<Map<String, Object>>) offer.get("lines");
    }
}
