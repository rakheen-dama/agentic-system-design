package com.agenticsystemdesign.planning;

import static com.agenticsystemdesign.planning.Scripted.answer;
import static com.agenticsystemdesign.planning.Scripted.byPurpose;
import static com.agenticsystemdesign.planning.Scripted.label;
import static com.agenticsystemdesign.planning.Scripted.recall;
import static com.agenticsystemdesign.planning.Scripted.step;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.planning.desk.Desk;
import com.agenticsystemdesign.planning.desk.JobView;
import com.agenticsystemdesign.planning.factory.Factory;
import com.agenticsystemdesign.planning.factory.FactoryTools;
import com.agenticsystemdesign.planning.gateway.ModelAdapter;
import com.agenticsystemdesign.planning.plan.Tool;
import com.agenticsystemdesign.planning.gateway.ScriptedModel;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The desk as the app puts it together, with the limits from application.yaml, and its one lock. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.retry.base-delay=1ms"})
@AutoConfigureMockMvc
class DeskWiringTest {

    @Autowired MockMvc http;
    @Autowired JsonMapper json;
    @Autowired ModelAdapter adapter;
    @Autowired Factory factory;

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
    void callersAtTheSameTimeNeverWorkOnOneJobTogether() throws Exception {
        try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
            for (int round = 0; round < 300; round++) {
                Desk shared = Scripted.desk(new ScriptedModel(), new Factory());
                String id = shared.submit("Nuts in B-14!", recall("B-14", 1), null).id();
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Integer>> callers = IntStream.range(0, 8).mapToObj(i -> threads.submit(() -> {
                    start.await();
                    return Scripted.workItOff(shared).size();
                })).toList();
                start.countDown();
                int ticks = 0;
                for (Future<Integer> caller : callers) {
                    ticks += caller.get();
                }
                assertThat(ticks).as("round %d: the plan and its five steps", round).isEqualTo(6);
                assertThat(shared.find(id).orElseThrow().done()).extracting(JobView.Done::id)
                        .containsExactly("s1", "s2", "s3", "s4", "s5");
            }
        }
    }

    @Test
    void everyJobPaysForItsOwnCalls() {
        model.respondWith(byPurpose(request -> label("NOW", "SAFETY"), request ->
                answer(request.messages().getLast().content().startsWith("The job:") ? recall("B-12", 1)
                        : recall("B-14", 6))));
        String first = submit("Nuts in a B-12 bar!");
        String second = submit("Nuts in another B-12 bar!");
        desk.post("/desk/work?ticks=100");

        for (String id : List.of(first, second)) {
            assertThat(job(id).path("state").asString()).isEqualTo("DONE");
            assertThat(desk.get("/runs/" + job(id).path("runId").asString()).path("totals").path("calls").asInt())
                    .as("%s: its label, its first plan and its new plan", id).isEqualTo(3);
        }
    }

    @Test
    void theAppUsesTheLimitsInItsSettings() {
        String unreadable = submit("Nuts!"); // the scripted model answers nothing useful by itself
        desk.post("/desk/work");
        assertThat(job(unreadable).path("state").asString()).isEqualTo("NEEDS_A_PERSON");
        assertThat(Scripted.planningQuestions(model)).as("plan-tries: 3").hasSize(3);

        model.enqueueReply(label("NOW", "SAFETY"));
        IntStream.rangeClosed(1, 4).forEach(i -> model.enqueueReply(answer(List.of(step("s" + i, "trace_shipments",
                List.of("B-07", "B-09", "B-10", "B-14").get(i - 1), i == 1 ? "NOT_SHIPPED" : "SHIPPED")))));
        String surprised = submit("Where is everything?");
        desk.post("/desk/work");
        assertThat(job(surprised).path("plans")).as("max-replans: 2, after the first plan").hasSize(3);

        model.reset();
        model.enqueueReply(label("THIS_WEEK", "BUSINESS")).enqueueReply(answer(List.of(
                step("s1", "test_batch", "B-09", "NO_NUTS"), step("s2", "release_hold", "B-09", "RELEASED", "s1"))));
        String quiet = submit("B-09 can ship again if it's free of nuts.");
        desk.post("/desk/work?ticks=2");
        model.enqueueReply(label("NOW", "SAFETY"));
        desk.post("/jobs", "request", "Nuts in a B-14 bar!", "plan", recall("B-14", 1));
        assertThat(desk.post("/desk/work").get(5).path("job").asString()).as("age-per-tick: 1").isEqualTo(quiet);
    }

    @Test
    void theFactoryIsShownAsItWasAtOneMoment() throws Exception {
        List<Tool> tools = FactoryTools.of(factory);
        Tool hold = tools.stream().filter(tool -> tool.name().equals("hold_stock")).findFirst().orElseThrow();
        Tool release = tools.stream().filter(tool -> tool.name().equals("release_hold")).findFirst().orElseThrow();
        AtomicBoolean done = new AtomicBoolean();
        try (ExecutorService toggler = Executors.newSingleThreadExecutor()) {
            try {
                toggler.submit(() -> {
                    while (!done.get()) {
                        hold.action().apply(new Tool.Input("B-14", List.of()));
                        release.action().apply(new Tool.Input("B-14", List.of()));
                    }
                });
                for (int i = 0; i < 3_000; i++) {
                    JsonNode view = desk.get("/factory");
                    boolean held = view.path("batches").valueStream().anyMatch(batch ->
                            batch.path("batch").asString().equals("B-14") && batch.path("held").asBoolean());
                    boolean shipping = view.path("wrong").valueStream().anyMatch(line ->
                            line.asString().equals("B-14 contains nuts, and the warehouse still ships it."));
                    assertThat(held).as("look %d: on hold or said to be shipping, never both or neither", i)
                            .isNotEqualTo(shipping);
                }
            } finally {
                done.set(true); // before the executor's close, which waits for the toggler
            }
        }
        desk.post("/demo/reset");
    }

    private String submit(String request) {
        return desk.post("/jobs", "request", request).path("id").asString();
    }

    private JsonNode job(String id) {
        return desk.get("/jobs/" + id);
    }
}
