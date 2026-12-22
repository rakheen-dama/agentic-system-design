package com.agenticsystemdesign.a2a;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.a2a.TwoHouses.Answer;
import com.agenticsystemdesign.a2a.gateway.ModelException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** The kitchen takes too long. Cancelling has to stop the work, not only change a word in its record. */
class CancelTest {

    @Test
    void anOrderPastItsDeadlineIsCancelledAndHoldsNothing() throws Exception {
        try (TwoHouses houses = new TwoHouses().openDesk()) {
            CompletableFuture<Boolean> interrupted = new CompletableFuture<>();
            houses.model().enqueue(TwoHouses::asTheLiveModelDid).enqueue(request -> {
                try {
                    new CountDownLatch(1).await(60, TimeUnit.SECONDS); // the main course isn't planned in time
                } catch (InterruptedException e) {
                    interrupted.complete(true);
                }
                throw new ModelException(ModelException.Kind.CANCELLED, "interrupted", null);
            });

            Answer answer = houses.lunch(TwoHouses.FRIDAY_19 + ", \"limitSeconds\": 10"); // from the card on: a cold context needs some

            assertThat(answer.kind()).as("by the kitchen's own record").isEqualTo("NOT_ARRANGED");
            assertThat(answer.did("CANCEL")).hasSize(1);
            assertThat(houses.tasks()).singleElement().satisfies(task -> {
                assertThat(task.path("id").asString()).isEqualTo(answer.taskId());
                assertThat(task.path("state").asString()).isEqualTo("CANCELED");
            });
            assertThat(interrupted.get(30, TimeUnit.SECONDS)).as("the work itself has stopped").isTrue();
            assertThat(houses.model().received()).as("no dessert was planned").hasSize(2);
            assertThat(houses.holds()).isEmpty();
        }
    }
}
