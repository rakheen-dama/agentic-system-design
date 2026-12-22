package com.agenticsystemdesign.a2a;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.a2a.TwoHouses.Answer;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

/** The line between two organisations breaks. What has happened on the other side, and what may we say about it? */
class LostConnectionTest {

    private static final String LOSE_THE_ANSWER = ", \"drop\": \"BEFORE_FIRST_EVENT\"";

    private static TwoHouses houses;

    @BeforeAll
    static void start() {
        houses = new TwoHouses().openDesk();
    }

    @AfterAll
    static void stop() {
        houses.close();
    }

    @BeforeEach
    void reset() {
        houses.reset();
    }

    @Test
    void aLostAnswerDoesNotOrderTheLunchTwice() {
        Answer trusting = houses.lunch(TwoHouses.FRIDAY_12 + LOSE_THE_ANSWER + ", \"trusting\": true");
        houses.awaitTheKitchen();
        assertThat(trusting.kind()).isEqualTo("ARRANGED");
        assertThat(houses.tasks()).as("two menus for one lunch").hasSize(2);
        assertThat(houses.modelCalls()).isEqualTo(6);
        assertThat(houses.holds()).hasSize(2);
        assertThat(trusting.did("SEND")).extracting(send -> send.path("messageId").asString())
                .as("a new id each time").hasSize(2).doesNotHaveDuplicates();

        houses.reset();
        Answer pattern = houses.lunch(TwoHouses.FRIDAY_12 + LOSE_THE_ANSWER);
        assertThat(houses.tasks()).hasSize(1);
        assertThat(houses.modelCalls()).isEqualTo(3);
        assertThat(houses.holds()).hasSize(1);
        assertThat(pattern.sends()).isEqualTo(2);
        assertThat(pattern.did("SEND")).hasSize(2);
        assertThat(pattern.did("SEND").getFirst()).as("the same message").isEqualTo(pattern.did("SEND").getLast());
        assertThat(pattern.did("LOST")).hasSize(1);
        assertThat(pattern.taskId()).isEqualTo(houses.tasks().getFirst().path("id").asString());
        assertThat(pattern.kind()).as("the same lunch, checked").isEqualTo("NOT_MET");
        assertThat(pattern.reasons()).contains("main: 0 of 6 vegan portions");
    }

    @Test
    void droppedMidwayTheDeskPicksUpTheSameTask() {
        CountDownLatch subscribedAgain = new CountDownLatch(1);
        // The menu can't be finished before the desk is back: the last course waits until it has heard from the task.
        houses.model().respondWith(request -> {
            if (request.messages().getLast().content().startsWith("Course: dessert")) {
                TaskBookTest.waitFor(subscribedAgain);
            }
            return TwoHouses.asTheLiveModelDid(request);
        });
        try (Relay relay = new Relay(houses.catererUrl("")); TwoHouses.Desk hall = houses.anotherDesk(relay.url())) {
            relay.event = event -> {
                if (event.operation().equals("SubscribeToTask")) {
                    subscribedAgain.countDown();
                }
                return event.json();
            };

            Answer answer = hall.lunch(TwoHouses.FRIDAY_19 + ", \"drop\": \"MIDWAY\"");

            assertThat(answer.kind()).isEqualTo("ARRANGED");
            assertThat(relay.operations()).containsExactly("SendStreamingMessage", "SubscribeToTask");
            assertThat(answer.sends()).isEqualTo(1);
            assertThat(answer.did("SUBSCRIBE")).singleElement().satisfies(subscription ->
                    assertThat(subscription.path("taskId").asString()).isEqualTo(answer.taskId()));
            assertThat(answer.did("EVENT")).as("what is missed is missed; the task's state isn't").last()
                    .satisfies(event -> assertThat(event.path("state").asString()).isEqualTo("COMPLETED"));
        }
        assertThat(houses.tasks()).hasSize(1);
        assertThat(houses.modelCalls()).isEqualTo(3);
        assertThat(houses.holds()).hasSize(1);
    }

    @Test
    void afterALostAnswerARefusalDoesNotMeanNotArranged() {
        houses.withdrawTheHallsTokenAfter(1);
        Answer lostThenRefused = houses.lunch(TwoHouses.FRIDAY_19 + LOSE_THE_ANSWER);
        assertThat(lostThenRefused.kind()).isEqualTo("UNKNOWN");
        assertThat(lostThenRefused.did("LOST")).hasSize(1);
        assertThat(lostThenRefused.did("REFUSED")).singleElement().satisfies(refusal ->
                assertThat(refusal.path("why").asString()).isEqualTo("HTTP 401"));
        houses.awaitTheKitchen();
        assertThat(houses.holds()).as("it was arranged after all").hasSize(1);

        houses.reset();
        houses.withdrawTheHallsTokenAfter(0);
        Answer refused = houses.lunch(TwoHouses.FRIDAY_19);
        assertThat(refused.kind()).as("the same 401, before anything was sent").isEqualTo("NOT_ARRANGED");
        assertThat(houses.tasks()).isEmpty();

        // The kitchen says yes, and the hall can't read it: the task has no status. The SDK's client reports that as
        // "invalid parameters", which is also what a real refusal looks like.
        for (boolean onlyTheFirst : new boolean[] {true, false}) {
            houses.reset();
            try (Relay relay = new Relay(houses.catererUrl("")); TwoHouses.Desk hall = houses.anotherDesk(relay.url())) {
                relay.event = event -> onlyTheFirst && relay.operations().size() > 1 ? event.json()
                        : withoutStatus(event.json());

                Answer unreadable = hall.lunch(TwoHouses.FRIDAY_19);

                assertThat(unreadable.kind()).isEqualTo(onlyTheFirst ? "ARRANGED" : "UNKNOWN");
                houses.awaitTheKitchen();
                assertThat(houses.tasks()).hasSize(1);
                assertThat(houses.holds()).hasSize(1);
            }
        }
    }

    private static String withoutStatus(String json) {
        ObjectNode event = (ObjectNode) TwoHouses.JSON.readTree(json);
        event.path("result").forEach(result -> ((ObjectNode) result).remove("status"));
        return event.toString();
    }
}
