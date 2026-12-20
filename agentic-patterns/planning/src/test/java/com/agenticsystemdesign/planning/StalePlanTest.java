package com.agenticsystemdesign.planning;

import static com.agenticsystemdesign.planning.Scripted.answer;
import static com.agenticsystemdesign.planning.Scripted.label;
import static com.agenticsystemdesign.planning.Scripted.recall;
import static com.agenticsystemdesign.planning.Scripted.step;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.planning.gateway.Message;
import com.agenticsystemdesign.planning.gateway.ModelAdapter;
import com.agenticsystemdesign.planning.gateway.ModelRequest;
import com.agenticsystemdesign.planning.gateway.ScriptedModel;
import com.agenticsystemdesign.planning.plan.Step;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A good plan for B-12 goes stale at its second step: the test finds B-12 clean, and the nuts are in B-14. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.retry.base-delay=1ms"})
@AutoConfigureMockMvc
class StalePlanTest {

    private static final String REQUEST = "Nuts in a B-12 bar. Get the batch back.";

    @Autowired MockMvc http;
    @Autowired JsonMapper json;
    @Autowired ModelAdapter adapter;

    private DeskHttp desk;
    private ScriptedModel model;

    @BeforeEach
    void freshFactory() {
        desk = new DeskHttp(http, json);
        desk.post("/demo/reset");
        model = (ScriptedModel) adapter;
        model.reset();
    }

    @Test
    void aSurpriseEndsThePlanEvenWhenNobodyCanWriteANewOne() {
        // Without the pattern, the list is carried out to its end.
        JsonNode log = desk.post("/blind", "plan", recall("B-12", 1));
        assertThat(log.findValuesAsString("outcome")).containsExactly("HELD", "NO_NUTS", "SHIPPED", "TOLD", "BOOKED");
        assertThat(desk.get("/factory").path("wrong").valueStream().map(JsonNode::asString)).containsExactly(
                "B-12 is clean, and 3 shops were told to take it off the shelf.",
                "B-14 contains nuts, and the warehouse still ships it.",
                "B-14 contains nuts and is on sale in Station Kiosk and Harbour Deli.");

        // With it: plan, hold, test, and then there is nothing left to carry out.
        desk.post("/demo/reset");
        model.enqueueReply(label("NOW", "SAFETY")).enqueueReply(answer(recall("B-12", 1)));
        String job = desk.post("/jobs", "request", REQUEST).path("id").asString();
        desk.post("/desk/work?ticks=3");
        JsonNode surprised = desk.get("/jobs/" + job);
        assertThat(surprised.path("state").asString()).isEqualTo("NEEDS_PLAN");
        assertThat(surprised.path("why").asString())
                .isEqualTo("needs a plan: s2 was expected to end in NUTS_FOUND, but ended in NO_NUTS");
        assertThat(surprised.path("toCome")).isEmpty();
        assertThat(desk.get("/runs/" + surprised.path("runId").asString()).path("trace").findValuesAsString("expected"))
                .as("the trace holds each step with the outcome it counted on").containsExactly("HELD", "NUTS_FOUND");

        // The model is down. The old plan isn't a fallback; a person is.
        model.respondWith(Scripted::down);
        desk.post("/desk/work");
        JsonNode closed = desk.get("/jobs/" + job);
        assertThat(closed.path("state").asString()).isEqualTo("NEEDS_A_PERSON");
        assertThat(closed.path("report").asString())
                .contains("s2 was expected to end in NUTS_FOUND, but ended in NO_NUTS; no usable plan: scripted outage",
                        "Done:\n- s1 hold_stock B-12: The warehouse no longer ships B-12.\n"
                                + "- s2 test_batch B-12: B-12 is clean.",
                        "Dropped, never done:\n- s3 trace_shipments B-12\n- s4 tell_shops B-12\n"
                                + "- s5 collect_stock B-12");
        assertThat(desk.batch("B-12").path("held").asBoolean()).isTrue();
        assertThat(desk.batch("B-12").path("told")).isEmpty();
    }

    @Test
    void aNewPlanChangesOnlyWhatIsStillToCome() {
        // The first new plan tries to begin again: it takes a finished step's id and repeats the hold.
        List<Step> again = List.of(step("s1", "hold_stock", "B-12", "HELD"),
                step("s6", "test_batch", "B-14", "NO_NUTS"));
        model.enqueueReply(label("NOW", "SAFETY")).enqueueReply(answer(recall("B-12", 1)))
                .enqueueReply(answer(again)).enqueueReply(answer(recall("B-14", 6)));
        String job = desk.post("/jobs", "request", REQUEST).path("id").asString();
        desk.post("/desk/work?ticks=3");
        JsonNode before = desk.get("/jobs/" + job).path("done");
        JsonNode replanned = desk.post("/desk/work?ticks=1").get(0);
        desk.post("/desk/work");

        List<String> questions = Scripted.planningQuestions(model);
        assertThat(questions).hasSize(3);
        assertThat(questions.get(1)).as("the surprise, after what was done").isEqualTo("""
                The job, as it came in: Nuts in a B-12 bar. Get the batch back.
                Done so far, and it stays done:
                - s1 hold_stock B-12: HELD. The warehouse no longer ships B-12.
                - s2 test_batch B-12: NO_NUTS. B-12 is clean. The bar that was sent in came from batch B-14, in the wrong wrapper. B-14 is the batch to check.

                Nobody expected this: test_batch B-12 ended in NO_NUTS, not in NUTS_FOUND. B-12 is clean. The bar that was sent in came from batch B-14, in the wrong wrapper. B-14 is the batch to check.
                The old plan is dropped. Plan what has to be done now that this is known, with ids from s6. Use what the steps found out, not what the job assumed.""");
        assertThat(model.received()).as("it answers at once, in the schema's words").allSatisfy(request -> {
            assertThat(request.think()).isFalse();
            assertThat(request.temperature()).isZero();
            assertThat(request.responseSchema()).isNotNull();
        });
        ModelRequest corrected = model.received().getLast();
        assertThat(corrected.messages()).as("it sees the answer that was refused, and why").hasSize(4);
        assertThat(corrected.messages().get(2)).isEqualTo(Message.assistant(answer(again)));
        assertThat(corrected.responseSchema().at("/properties/steps/items/properties/tool/enum")).as("the six tools")
                .hasSize(6);
        assertThat(model.received().getLast().messages().getFirst().content())
                .as("the model is told the rules that the validator enforces")
                .contains("- tell_shops: tell the shops that got the batch to take it off the shelf. Ends in TOLD. Only after "
                        + "test_batch ended in NUTS_FOUND and trace_shipments ended in SHIPPED for the same batch. "
                        + "Then it must be done.", "Must be done if test_batch ends in NUTS_FOUND for the batch.");
        assertThat(replanned.path("refused").get(0).valueStream().map(JsonNode::asString)).containsExactly(
                "s1: this id belongs to a finished step; use a new id",
                "s1: hold_stock of B-12 is already done, in s1");
        assertThat(questions.get(2)).contains("- s1: this id belongs to a finished step; use a new id");

        JsonNode after = desk.get("/jobs/" + job);
        assertThat(after.path("state").asString()).isEqualTo("DONE");
        assertThat(after.path("done").get(0)).isEqualTo(before.get(0));
        assertThat(after.path("done").get(1)).isEqualTo(before.get(1));
        assertThat(after.path("done").findValuesAsString("id"))
                .containsExactly("s1", "s2", "s6", "s7", "s8", "s9", "s10");
        assertThat(after.path("plans")).hasSize(2);
        assertThat(after.path("plans").get(0).path("dropped").findValuesAsString("id"))
                .containsExactly("s3", "s4", "s5");
        assertThat(after.path("report").asString()).as("the same tools were used, but on another batch")
                .endsWith("Dropped, never done:\n- s3 trace_shipments B-12\n- s4 tell_shops B-12\n"
                        + "- s5 collect_stock B-12");
        assertThat(desk.batch("B-14").path("told")).hasSize(2);
        assertThat(desk.batch("B-12").path("told")).isEmpty();
        assertThat(desk.get("/factory").path("wrong")).isEmpty();
    }
}
