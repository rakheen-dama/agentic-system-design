package com.agenticsystemdesign.exceptionhandlingrecovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer.Fate;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ScriptedModel;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Faults;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Faults.Fault;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Faults.Kind;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Faults.Operation;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.SupplierBook;
import com.agenticsystemdesign.exceptionhandlingrecovery.support.PlanBench;
import com.agenticsystemdesign.exceptionhandlingrecovery.support.TemporalDevServer;
import com.agenticsystemdesign.exceptionhandlingrecovery.temporal.Workers;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The whole app against a real Temporal server, over HTTP. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.budget-usd=0.02",
        "outside.file=build/test-outside/crash.jsonl"})
@AutoConfigureMockMvc
@Import(TemporalDevServer.class)
class CrashTest {

    private static final String HARBOUR = "HARBOUR_COACHES";

    @Autowired
    private MockMvcTester http;
    @Autowired
    private JsonMapper json;
    @Autowired
    private ScriptedModel model;
    @Autowired
    private SupplierBook book;
    @Autowired
    private Faults faults;
    @Autowired
    private Workers workers;

    @Test
    void twoCrashesLaterEverythingIsUndoneOnceAndPaidForOnce() {
        book.reset();
        model.respondWith(request -> PlanBench.ticks(request, PlanBench.NEEDS));
        faults.arm(new Fault(HARBOUR, Operation.BOOK, Kind.LOSE_ANSWER, 1, 60));
        faults.arm(new Fault(HARBOUR, Operation.CANCEL, Kind.LOSE_ANSWER, 1, 60));
        var accepted = http.post().uri("/plans").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(PlanBench.MARCH_13)).exchange();
        assertThat(accepted).hasStatus(HttpStatus.ACCEPTED);
        String id = json.readTree(accepted.getResponse().getContentAsByteArray()).path("id").stringValue();
        String coach = id + "-2";

        crashOnce(coach, Fate.BOOKED);    // Harbour has booked; its answer is still on the way
        crashOnce(coach, Fate.CANCELLED); // Harbour has cancelled; the same again

        await().atMost(Duration.ofSeconds(60)).until(() -> !plan(id).path("status").stringValue().equals("WORKING"));
        JsonNode plan = plan(id);
        assertThat(plan.path("status").stringValue()).isEqualTo("NOTHING_SUITS");
        assertThat(book.standing()).isEmpty();
        assertThat(faults.requests(Operation.BOOK, coach)).as("asked again under its key").isEqualTo(2);
        assertThat(faults.requests(Operation.CANCEL, coach)).isEqualTo(2);
        assertThat(book.fates()).filteredOn(line -> line.supplier().equals(HARBOUR)).as("one key, one booking")
                .singleElement().satisfies(line -> assertThat(line.reference()).isEqualTo("B-0002"));
        assertThat(faults.requests(Operation.BOOK, id + "-1")).as("the hall isn't booked again").isEqualTo(1);
        assertThat(faults.requests(Operation.CANCEL, id + "-1")).isEqualTo(1);
        assertThat(model.received()).as("the model isn't asked again about the hall").hasSize(3);
        assertThat(plan.path("calls").intValue()).isEqualTo(3);
        assertThat(plan.path("trace")).hasSize(3);
    }

    /** Waits until this key has this fate, then replaces the worker that is still waiting for the answer. */
    private void crashOnce(String key, Fate fate) {
        await().atMost(Duration.ofSeconds(60)).until(() -> book.fates().stream()
                .anyMatch(line -> line.key().equals(key) && line.fate() == fate));
        workers.kill();
        workers.start();
    }

    private JsonNode plan(String id) {
        var response = http.get().uri("/plans/" + id).exchange();
        assertThat(response).hasStatusOk();
        return json.readTree(response.getResponse().getContentAsByteArray());
    }
}
