package com.agenticsystemdesign.a2a;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.a2a.TwoHouses.Answer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** The kitchen restarts and has forgotten our task. "Not found" isn't "not arranged". */
class RestartTest {

    @Test
    void afterThePartnerForgetsTheDeskSaysItDoesNotKnow() throws Exception {
        try (TwoHouses houses = new TwoHouses(); Relay relay = new Relay(houses.catererUrl(""))) {
            houses.openDesk(relay.url());
            CountDownLatch theDeskKnowsTheTask = new CountDownLatch(1);
            CountDownLatch never = new CountDownLatch(1);
            houses.model().respondWith(request -> {
                TaskBookTest.waitFor(never); // until the kitchen stops, which interrupts it
                throw new IllegalStateException("the kitchen was stopped");
            });
            relay.event = event -> {
                if (event.number() == 2) { // the first one, with the task's id, is on its way to the desk
                    theDeskKnowsTheTask.countDown();
                }
                return event.json();
            };
            CompletableFuture<Answer> customer =
                    CompletableFuture.supplyAsync(() -> houses.lunch(TwoHouses.FRIDAY_19));
            assertThat(theDeskKnowsTheTask.await(60, TimeUnit.SECONDS)).isTrue();
            String taskId = houses.tasks().getFirst().path("id").asString();

            houses.restartCaterer();
            Answer answer = customer.get(120, TimeUnit.SECONDS);

            assertThat(answer.kind()).isEqualTo("UNKNOWN");
            assertThat(answer.taskId()).as("for the person who rings them").isEqualTo(taskId);
            assertThat(answer.text()).contains("It may have been arranged").contains(taskId);
            assertThat(answer.sends()).isEqualTo(1);
            assertThat(houses.tasks()).as("the new kitchen got no second order").isEmpty();
        }
    }
}
