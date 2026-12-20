package com.agenticsystemdesign.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.routing.centre.Booking;
import com.agenticsystemdesign.routing.centre.Booking.Status;
import com.agenticsystemdesign.routing.centre.CentreDesk;
import com.agenticsystemdesign.routing.gateway.ModelRequest;
import com.agenticsystemdesign.routing.gateway.ScriptedModel;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The lesson in one test, over HTTP: the same message with and without the pattern. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.budget-usd=0.02"})
@AutoConfigureMockMvc
class FrontDeskTest {

    private static final String THURSDAY = "I can't make Thursday, please cancel it.";

    @Autowired
    private MockMvcTester http;
    @Autowired
    private JsonMapper json;
    @Autowired
    private ScriptedModel model;
    @Autowired
    private CentreDesk centre;

    @BeforeEach
    void reset() {
        model.reset();
        centre.reset();
    }

    @Test
    void anAmbiguousCancellationIsAskedAboutInsteadOfGuessed() {
        // Without the pattern: one route has to be named. It sees one booking on Thursday, and cancels it.
        model.enqueueReply("{\"choice\": \"CLASS_BOOKINGS\"}")
                .enqueueToolCall("cancel_class", "{\"ref\": \"CL-207\"}").enqueueReply("I cancelled your swim.");
        JsonNode guess = ask(Map.of("member", "nadia", "message", THURSDAY, "forced", true));
        assertThat(guess.path("kind").asString()).isEqualTo("ANSWERED");
        assertThat(guess.path("changes").get(0).asString()).contains("CL-207");
        assertThat(cancelled()).as("nobody asked Nadia which Thursday booking she meant").containsExactly("CL-207");
        ModelRequest forced = model.received().getFirst();

        // With it: both routes are named, so nobody is sent to work.
        reset();
        model.enqueueReply("{\"candidates\": [\"CLASS_BOOKINGS\", \"ROOM_HIRE\"]}");
        JsonNode question = ask(Map.of("member", "nadia", "message", THURSDAY));
        assertThat(question.path("kind").asString()).isEqualTo("QUESTION");
        assertThat(question.path("text").asString())
                .isEqualTo("Is this about your class bookings or your room hire? If not, please put it another way.");
        assertThat(question.path("options").findValuesAsString("id")).containsExactly("CLASS_BOOKINGS", "ROOM_HIRE");
        assertThat(model.received()).extracting(ModelRequest::purpose).containsExactly("router");
        assertThat(cancelled()).isEmpty();

        // A fair comparison: both routers are told the same about the teams. Only the question differs.
        String listing = model.received().getFirst().messages().getFirst().content();
        assertThat(forced.messages().getFirst().content())
                .startsWith(listing.substring(0, listing.indexOf("List every team"))).contains("Pick the one team");
        assertThat(forced.responseSchema().at("/properties/choice/enum").size()).isEqualTo(4);

        // She picks: her word isn't classified again, and the right booking goes.
        model.reset();
        model.enqueueToolCall("cancel_room", "{\"ref\": \"RM-118\"}").enqueueReply("I cancelled Studio 2.");
        JsonNode picked = ask(Map.of("member", "nadia", "message", THURSDAY, "choice", "ROOM_HIRE"));
        assertThat(picked.path("by").asString()).isEqualTo("MEMBER");
        assertThat(model.received()).extracting(ModelRequest::purpose).containsExactly("handler", "handler");
        assertThat(cancelled()).containsExactly("RM-118");
    }

    private JsonNode ask(Map<String, Object> body) {
        var response = http.post().uri("/ask").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)).exchange();
        assertThat(response).hasStatusOk();
        return json.readTree(response.getResponse().getContentAsByteArray());
    }

    private List<String> cancelled() {
        return centre.bookings("nadia").stream().filter(b -> b.status() == Status.CANCELLED).map(Booking::ref).toList();
    }
}
