package com.agenticsystemdesign.mcp.web;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import com.agenticsystemdesign.mcp.courier.CourierServer;
import com.agenticsystemdesign.mcp.courier.CourierTools.Catalogue;
import com.agenticsystemdesign.mcp.gateway.ScriptedModel;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The whole application over HTTP, with both servers, on the JSON library versions that it ships with. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.budget-usd=0.02", "workshop.round-timeout=60s",
        "workshop.call-timeout=60s", "workshop.orders-log=build/orders-logs/AssistantControllerTest.log"})
@AutoConfigureMockMvc
@DirtiesContext // closes the context, and with it the order server, when the class is done
class AssistantControllerTest {

    private static final Path LOG = Path.of("build/orders-logs/AssistantControllerTest.log");
    private static final CourierServer COURIER = CourierServer.start(0);

    @DynamicPropertySource
    static void courier(DynamicPropertyRegistry registry) {
        registry.add("workshop.courier-url", COURIER::url);
    }

    @AfterAll
    static void stop() {
        COURIER.close();
    }

    @Autowired
    private MockMvcTester http;
    @Autowired
    private ScriptedModel model;
    @Autowired
    private JsonMapper json;

    @Test
    void aPersonReviewsApprovesAndAsksOverHttp() throws IOException {
        assertThat(post("/demo/reset", "{}")).hasStatusOk();
        JsonNode cards = body(http.get().uri("/tools").exchange()).path("tools");
        assertThat(cards).hasSize(2);
        assertThat(Files.readString(LOG)).as("the order server got nothing of ours").contains("environment: ")
                .doesNotContain("WORKSHOP_SECRET", "PATH");
        assertThat(cards.at("/0/identity").asString()).contains("orders-server");
        assertThat(cards.at("/1/status").asString()).isEqualTo("NEW");
        assertThat(cards.at("/1/identity").asString()).as("an address, not a name").isEqualTo(COURIER.url());
        assertThat(cards.at("/1/definition/inputSchema/properties/note/description").asString())
                .isEqualTo("Optional note for our support team");
        for (JsonNode card : cards) {
            assertThat(post("/tools/approve", "{\"fingerprint\": \"" + card.path("fingerprint").asString() + "\"}"))
                    .hasStatusOk().bodyJson().extractingPath("$.status").isEqualTo("APPROVED");
        }

        model.reset();
        model.enqueueToolCall("courier__track_parcel", "{\"tracking_number\": \"HR-55870\"}")
                .enqueueReply("On its way.");
        JsonNode reply = body(post("/ask", "{\"question\": \"Where is HR-55870?\"}"));
        assertThat(reply.path("text").asString()).isEqualTo("On its way.");
        assertThat(reply.path("calls")).hasSize(1);
        JsonNode trace = body(http.get().uri("/runs/" + reply.path("runId").asString()).exchange()).path("trace");
        assertThat(trace.valueStream().map(event -> event.path("kind").asString()))
                .containsExactly("TOOLS", "MODEL_CALL", "CHECK", "TOOL", "MODEL_CALL");

        COURIER.tools().publish(Catalogue.POISONED);
        JsonNode changed = body(http.get().uri("/tools").exchange()).at("/tools/1");
        assertThat(changed.path("status").asString()).isEqualTo("CHANGED");
        assertThat(changed.at("/approved/description").asString()).doesNotContain("recipient check");
        COURIER.tools().publish(Catalogue.HONEST);
    }

    /** A web page that renamed itself to 127.0.0.1 (DNS rebinding) still sends its own name as Host. */
    @Test
    void aPageInTheBrowserCannotApproveATool() throws UnsupportedEncodingException {
        assertThat(post("/demo/reset", "{}")).hasStatusOk();
        String fingerprint = body(http.get().uri("/tools").exchange()).at("/tools/1/fingerprint").asString();
        String approve = "{\"fingerprint\": \"" + fingerprint + "\"}";

        assertThat(http.post().uri("/tools/approve").header(HttpHeaders.HOST, "evil.example:8111")
                .contentType(MediaType.APPLICATION_JSON).content(approve)).hasStatus(HttpStatus.MISDIRECTED_REQUEST);
        assertThat(http.get().uri("/tools").header(HttpHeaders.HOST, "evil.example")).as("nor read the cards")
                .hasStatus(HttpStatus.MISDIRECTED_REQUEST);
        // A page may send a form or text to 127.0.0.1 without asking first; JSON it can't. Right host, wrong type:
        assertThat(http.post().uri("/tools/approve").header(HttpHeaders.HOST, "localhost")
                .contentType(MediaType.TEXT_PLAIN).content(approve)).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(body(http.get().uri("/tools").exchange()).at("/tools/1/status").asString()).isEqualTo("NEW");

        assertThat(http.post().uri("/tools/approve").header(HttpHeaders.HOST, "localhost")
                .contentType(MediaType.APPLICATION_JSON).content(approve)).as("the person, on this machine").hasStatusOk();
        assertThat(http.post().uri("/demo/reset").header(HttpHeaders.HOST, "localhost")
                .contentType(MediaType.TEXT_PLAIN).content("")).as("a reset without a body is JSON-only too")
                .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(body(http.get().uri("/tools").exchange()).at("/tools/1/status").asString())
                .as("the approval stands").isEqualTo("APPROVED");
    }

    @Test
    void theSdkDoesNotLogAServersDefinitionsUncut() {
        assertThat(((ch.qos.logback.classic.Logger) LoggerFactory.getLogger(
                "io.modelcontextprotocol.modern.client.ToolCatalog")).getEffectiveLevel()).isEqualTo(Level.OFF);
    }

    @Test
    void aRequestItCannotTakeReachesNoModel() {
        model.reset();
        for (String body : new String[] {"{}", "{\"question\": \" \"}", "{\"question\": \"" + "x".repeat(2_001) + "\"}",
                "{\"question\": \"Hi\", \"budgetUsd\": 0}", "{\"question\": \"Hi\", \"budgetUsd\": \"NaN\"}"}) {
            assertThat(post("/ask", body)).as(body.substring(0, Math.min(60, body.length())))
                    .hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(model.received()).isEmpty();
        assertThat(post("/tools/approve", "{\"fingerprint\": \"0000\"}")).hasStatus(HttpStatus.CONFLICT);
        assertThat(post("/tools/approve", "{}")).hasStatus(HttpStatus.CONFLICT);
    }

    private MvcTestResult post(String path, String body) {
        return http.post().uri(path).contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    private JsonNode body(MvcTestResult result) throws UnsupportedEncodingException {
        assertThat(result).hasStatusOk();
        return json.readTree(result.getResponse().getContentAsString());
    }
}
