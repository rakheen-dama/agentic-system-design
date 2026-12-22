package com.agenticsystemdesign.a2a;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** A task id isn't a secret: knowing it gives a stranger nothing, not even that the task exists. */
class TaskBookTest {

    private static final String ORDER = """
            {"message": {"messageId": "order-1", "role": "ROLE_USER", "parts": [{"mediaType": "application/json",
             "data": {"date": "2027-03-19", "guests": 25, "vegans": 4, "noNuts": false}}]}}""";

    @Test
    void aStrangerCannotTellAPrivateTaskFromNoTask() throws Exception {
        try (TwoHouses houses = new TwoHouses()) {
            CountDownLatch planning = new CountDownLatch(1);
            CountDownLatch mayFinish = new CountDownLatch(1);
            houses.model().respondWith(request -> {
                planning.countDown();
                waitFor(mayFinish);
                return TwoHouses.asTheLiveModelDid(request);
            });
            CompletableFuture<String> ours = CompletableFuture.supplyAsync(() ->
                    houses.call("dev-wren-street", "SendStreamingMessage", ORDER).body());
            assertThat(planning.await(60, TimeUnit.SECONDS)).as("the kitchen started").isTrue();
            String taskId = houses.tasks().getFirst().path("id").asString();

            for (String operation : new String[] {"GetTask", "CancelTask", "SubscribeToTask"}) {
                JsonNode theirs = error(houses, operation, taskId);
                assertThat(theirs.path("code").asInt()).as(operation).isEqualTo(-32001); // task not found
                assertThat(theirs).as(operation + ": the same answer, whatever the id")
                        .isEqualTo(error(houses, operation, "no-such-task"));
            }
            assertThat(houses.call("dev-marsh-lane", "ListTasks", "{}").body()).doesNotContain(taskId);
            assertThat(houses.call("dev-wren-street", "ListTasks", "{}").body()).contains(taskId);

            mayFinish.countDown();
            assertThat(ours.get(60, TimeUnit.SECONDS)).as("nothing the stranger did stopped it").contains("TASK_STATE_COMPLETED");
            assertThat(houses.holds()).singleElement().satisfies(hold -> {
                assertThat(hold.taskId()).isEqualTo(taskId);
                assertThat(hold.caller()).isEqualTo("wren-street");
            });
        }
    }

    private static JsonNode error(TwoHouses houses, String operation, String taskId) {
        String answer = houses.call("dev-marsh-lane", operation, "{\"id\": \"" + taskId + "\"}").body();
        JsonNode error = TwoHouses.JSON.readTree(answer).path("error");
        assertThat(error.isObject()).as(operation + " -> " + answer).isTrue();
        return error;
    }

    /** Waits a minute at most, so that a test that goes wrong fails instead of hanging the build. */
    static void waitFor(CountDownLatch latch) {
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) {
                throw new IllegalStateException("waited a minute for a gate that never opened");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
