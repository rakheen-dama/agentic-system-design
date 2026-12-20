package com.agenticsystemdesign.planning;

import static com.agenticsystemdesign.planning.Scripted.answer;
import static com.agenticsystemdesign.planning.Scripted.label;
import static com.agenticsystemdesign.planning.Scripted.recall;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.planning.gateway.ModelAdapter;
import com.agenticsystemdesign.planning.gateway.ScriptedModel;
import com.agenticsystemdesign.planning.plan.Step;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.Resource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A plan that can't work: what it does when someone just starts, and what the desk makes of it. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.retry.base-delay=1ms"})
@AutoConfigureMockMvc
class PlanCheckTest {

    @Autowired MockMvc http;
    @Autowired JsonMapper json;
    @Autowired ModelAdapter adapter;
    @Value("classpath:demo/broken-plan.json") Resource brokenPlan;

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
    void aPlanThatCannotWorkIsRefusedBeforeAnythingIsDone() throws Exception {
        List<Step> broken = List.of(json.readValue(brokenPlan.getContentAsByteArray(), Step[].class));
        JsonNode untouched = desk.get("/factory");

        // Without the check: each step is tried when its turn comes, so the damage is done before the problem shows.
        JsonNode log = desk.post("/blind", "plan", broken);
        assertThat(log.findValuesAsString("outcome")).containsExactly("HELD", "NO_NUTS", "SHIPPED", "BOOKED",
                "STOPPED");
        assertThat(log.get(4).path("text").asString()).isEqualTo("there is no tool named publish_recall");
        assertThat(desk.batch("B-12").path("vans")).as("vans to shops that nobody told").hasSize(3);
        assertThat(desk.batch("B-12").path("told")).isEmpty();
        assertThat(desk.get("/factory").path("wrong").get(0).asString())
                .isEqualTo("A van was sent for B-12 to Rowan Street, Quay Market, Elm Corner, "
                        + "and nobody told them why.");

        // With it: refused as a whole, and the planner is told why.
        desk.post("/demo/reset");
        model.enqueueReply(label("NOW", "SAFETY")).enqueueReply(answer(recall("B-12", 1)));
        String job = desk.post("/jobs", "request", "Nuts in B-12!", "plan", broken).path("id").asString();
        desk.post("/desk/work?ticks=1");

        assertThat(desk.get("/factory")).isEqualTo(untouched);
        assertThat(Scripted.planningQuestions(model)).singleElement().asString()
                .contains("This plan can't be carried out, and none of it has been done:",
                        "- s5: there is no tool named publish_recall",
                        "- these steps wait for each other, so none can start: s4, s6");
        JsonNode planned = desk.get("/jobs/" + job);
        assertThat(planned.path("plans")).singleElement().satisfies(version -> {
            assertThat(version.path("by").asString()).isEqualTo("model");
            assertThat(version.path("steps")).hasSize(5);
        });
        JsonNode checked = desk.get("/runs/" + planned.path("runId").asString()).path("trace");
        assertThat(checked.findValuesAsString("by")).as("the trace says who wrote each plan")
                .containsExactly("supplied", "model");
        assertThat(checked.findValues("problems")).as("and what was wrong with it").extracting(JsonNode::size)
                .containsExactly(2, 0);
        desk.post("/desk/work"); // B-12 is clean, and nobody can plan on: the job ends with a person

        // An accepted plan runs in the order its steps depend on each other, whatever order they were written in.
        model.enqueueReply(label("NOW", "SAFETY"));
        String shuffled = desk.post("/jobs", "request", "Nuts in B-14!", "plan", recall("B-14", 1).reversed())
                .path("id").asString();
        assertThat(desk.post("/desk/work").get(0).path("did").asString()).isEqualTo("first plan (supplied)");
        JsonNode done = desk.get("/jobs/" + shuffled);
        assertThat(done.path("state").asString()).isEqualTo("DONE");
        assertThat(done.path("done").findValuesAsString("id")).containsExactly("s1", "s2", "s3", "s4", "s5");
        assertThat(done.path("plans").get(0).path("by").asString()).isEqualTo("supplied");
    }
}
