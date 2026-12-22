package com.agenticsystemdesign.exceptionhandlingrecovery.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelException;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ScriptedModel;
import com.agenticsystemdesign.exceptionhandlingrecovery.support.InMemoryTemporal;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.SupplierBook;
import com.agenticsystemdesign.exceptionhandlingrecovery.support.PlanBench;
import io.temporal.api.enums.v1.PendingActivityState;
import io.temporal.client.WorkflowClient;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.budget-usd=0.02",
        "outside.file=build/test-outside/controller.jsonl"})
@AutoConfigureMockMvc
@Import(InMemoryTemporal.class)
class PlanControllerTest {

    @Autowired
    private MockMvcTester http;
    @Autowired
    private JsonMapper json;
    @Autowired
    private ScriptedModel model;
    @Autowired
    private WorkflowClient temporal;
    @Autowired
    private SupplierBook book;

    @BeforeEach
    void reset() {
        model.reset();
        model.respondWith(request -> PlanBench.ticks(request, PlanBench.NEEDS));
        assertThat(http.post().uri("/demo/reset").contentType(MediaType.APPLICATION_JSON)).hasStatusOk();
    }

    @Test
    void aRequestItCannotTakeIsRefusedBeforeAnythingStarts() {
        for (String body : new String[] {"{\"people\": 40, \"wishes\": \"Hi\"}",
                "{\"day\": \"2027-03-13\", \"people\": 0, \"wishes\": \"Hi\"}",
                "{\"day\": \"2027-03-13\", \"people\": 201, \"wishes\": \"Hi\"}",
                "{\"day\": \"2027-03-13\", \"people\": 40, \"wishes\": \" \"}",
                "{\"day\": \"2027-03-13\", \"people\": 40, \"wishes\": \"" + "x".repeat(1_001) + "\"}"}) {
            assertThat(post("/plans", body)).hasStatus(HttpStatus.BAD_REQUEST);
            assertThat(post("/naive", body)).hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(post("/demo/faults", "{\"supplier\": \"NOBODY\", \"operation\": \"BOOK\", \"kind\": \"BUSY\", "
                + "\"times\": 1, \"seconds\": 0}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(model.received()).isEmpty();
        assertThat(http.get().uri("/plans/plan-nobody")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(http.delete().uri("/plans/plan-nobody")).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void aPlanIsCalledOffOverHttpAndOnlyWhileItIsOpen() {
        assertThat(post("/demo/faults", "{\"supplier\": \"HARBOUR_COACHES\", \"operation\": \"BOOK\", "
                + "\"kind\": \"LATE\", \"times\": 1, \"seconds\": 3}")).hasStatusOk();
        String id = body(post("/plans", json.writeValueAsString(PlanBench.MARCH_20))).path("id").stringValue();
        assertThat(id).as("the whole id: supplier keys start with it")
                .matches("plan-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
        // Called off once Harbour's booking is on its way: a call-off before it starts would mean that it never comes.
        // Once Harbour's entry exists, its booking is the only activity that can be running.
        await().atMost(Duration.ofSeconds(20)).until(() -> plan(id).path("entries").size() == 2
                && temporal.newUntypedWorkflowStub(id).describe()
                .getRawDescription().getPendingActivitiesList().stream()
                .anyMatch(call -> call.getState() == PendingActivityState.PENDING_ACTIVITY_STATE_STARTED));

        assertThat(http.delete().uri("/plans/" + id)).hasStatus(HttpStatus.ACCEPTED);
        await().atMost(Duration.ofSeconds(20)).until(() ->
                plan(id).path("status").stringValue().equals("CALLED_OFF"));
        assertThat(http.delete().uri("/plans/" + id)).hasStatus(HttpStatus.CONFLICT);
        assertThat(plan(id).path("entries")).as("a call-off stops the booking: nobody after Harbour is asked")
                .hasSize(2);

        await().atMost(Duration.ofSeconds(20)).until(() ->
                body(http.get().uri("/suppliers").exchange()).at("/keys/1/requests").intValue() == 1);
        JsonNode suppliers = body(http.get().uri("/suppliers").exchange());
        assertThat(suppliers.path("standing")).as("the late request came and booked nothing").isEmpty();
        assertThat(suppliers.at("/keys/1/fate").stringValue()).isEqualTo("NOTHING_THERE");
    }

    @Test
    void anotherHostStartsAndResetsNothing() {
        book.book("standing", "ST_ANNES", PlanBench.MARCH_20.day(), 40);
        String plan = json.writeValueAsString(PlanBench.MARCH_20);
        assertThat(http.post().uri("http://evil.example/plans").contentType(MediaType.APPLICATION_JSON).content(plan))
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(http.post().uri("http://evil.example/demo/reset")).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(http.post().uri("/demo/reset").header("Origin", "https://evil.example"))
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(http.post().uri("/demo/reset").contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .as("a form posted from another page").hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(http.post().uri("/demo/reset")).as("no content type").hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(model.received()).as("nothing started").isEmpty();

        assertThat(book.standing()).as("nothing was reset").extracting(SupplierBook.Line::key)
                .containsExactly("standing");
    }

    @Test
    void theAgentWithoutThePatternHasNothingToSayWithoutItsModel() {
        model.respondWith(request -> {
            throw new ModelException(ModelException.Kind.REJECTED, "down", null);
        });
        assertThat(post("/naive", json.writeValueAsString(PlanBench.MARCH_20)))
                .hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
    }

    private MvcTestResult post(String uri, String body) {
        return http.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    private JsonNode plan(String id) {
        return body(http.get().uri("/plans/" + id).exchange());
    }

    private JsonNode body(MvcTestResult response) {
        return json.readTree(response.getResponse().getContentAsByteArray());
    }
}
