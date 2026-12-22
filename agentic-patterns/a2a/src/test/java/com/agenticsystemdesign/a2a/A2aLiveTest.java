package com.agenticsystemdesign.a2a;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.a2a.TwoHouses.Answer;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Both orders against a kitchen with a real model: {@code ./gradlew :agentic-patterns:a2a:liveTest}. It prints what the
 * hall said and what the kitchen did. What the model cooks isn't asserted; one task per order is.
 */
@Tag("live")
class A2aLiveTest {

    @Test
    void aLostAnswerIsStillOneLunch() {
        try (TwoHouses houses = new TwoHouses("ollama").openDesk()) {
            for (int round = 1; round <= 2; round++) {
                for (String order : List.of(TwoHouses.FRIDAY_12 + ", \"drop\": \"BEFORE_FIRST_EVENT\"",
                        TwoHouses.FRIDAY_19)) {
                    houses.reset();
                    Answer answer = houses.lunch(order);
                    houses.awaitTheKitchen();
                    System.out.printf("LIVE %d %s | %s %s | %d sent, %d tasks, %d model calls, %d holds%n", round,
                            order, answer.kind(), answer.reasons(), answer.sends(), houses.tasks().size(),
                            houses.modelCalls(), houses.holds().size());
                    assertThat(houses.tasks()).hasSize(1);
                    assertThat(houses.holds()).hasSizeLessThanOrEqualTo(1);
                    assertThat(houses.modelCalls()).isLessThanOrEqualTo(8);
                }
            }
        }
    }
}
