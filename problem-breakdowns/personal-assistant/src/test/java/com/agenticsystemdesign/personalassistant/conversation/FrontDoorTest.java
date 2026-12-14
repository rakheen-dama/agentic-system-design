package com.agenticsystemdesign.personalassistant.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import com.agenticsystemdesign.personalassistant.gateway.ScriptedModel;
import com.agenticsystemdesign.personalassistant.identity.Role;
import com.agenticsystemdesign.personalassistant.identity.TokenService;
import com.agenticsystemdesign.personalassistant.support.AgentTestSupport;
import com.agenticsystemdesign.personalassistant.support.SseClient;
import com.agenticsystemdesign.personalassistant.support.SseClient.Frame;
import com.agenticsystemdesign.personalassistant.world.Persona;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;

/**
 * Component 1, the front door. A message is saved and acknowledged at once; the reply is generated in the background
 * and streams to the user's client, which can drop and reconnect without missing anything.
 */
class FrontDoorTest extends AgentTestSupport {

    @Autowired TokenService tokens;
    @Autowired JsonMapper json;

    @Test
    void aMessageIsAcceptedAtOnceAndTheReplyStreamsToAClientThatCanReconnect() throws Exception {
        Persona maya = newUser();
        String bearer = "Bearer " + tokens.mint(maya.userId(), Role.USER);
        var modelMayAnswer = new CountDownLatch(1);
        model.when("What's on this week?", ScriptedModel.AGENT, request -> {
            await(modelMayAnswer);
            return ScriptedModel.text("This week you have work drinks on Friday at 17:30.");
        });

        // POST answers 202 with the message's seq while the model hasn't answered yet: the message is saved, no more.
        HttpResponse<String> posted = HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri("/messages"))
                        .header("Authorization", bearer).header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"text\": \"What's on this week?\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(posted.statusCode()).isEqualTo(202);
        long seq = json.readTree(posted.body()).path("seq").asLong();
        assertThat(logs.of(cellOf(maya)).after(0)).extracting(Event::seq, Event::type)
                .containsExactly(tuple(seq, EventType.USER_MESSAGE));

        // The client streams the conversation: the message (its seq is the SSE id), then the reply as it is written
        // (deltas, no id), then the saved reply and the task's status.
        try (var client = new SseClient(uri("/messages"), bearer, null)) {
            assertThat(client.committed(1)).extracting(Frame::id, Frame::event)
                    .containsExactly(tuple(Long.toString(seq), "user_message"));
            modelMayAnswer.countDown();
            Frame delta = client.next(f -> "delta".equals(f.event()));
            assertThat(delta.id()).isNull();
            assertThat(delta.data()).contains("\"text\":\"This ");
            Frame reply = client.next(Frame::committed);
            assertThat(reply.event()).isEqualTo("assistant_message");
            assertThat(reply.data()).contains("This week you have work drinks on Friday at 17:30.");
            assertThat(client.next(Frame::committed).data()).contains("\"status\":\"DONE\"");
        }

        // Reconnecting with Last-Event-ID replays exactly what came after it, once each.
        try (var resumed = new SseClient(uri("/messages"), bearer, seq)) {
            assertThat(resumed.committed(2)).extracting(Frame::event)
                    .containsExactly("assistant_message", "task_status");
            resumed.assertNothingMoreWithin(300);
        }
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
