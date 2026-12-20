package com.agenticsystemdesign.planning;

import com.agenticsystemdesign.planning.gateway.ModelAdapter;
import com.agenticsystemdesign.planning.gateway.ModelException;
import com.agenticsystemdesign.planning.gateway.ModelGateway;
import com.agenticsystemdesign.planning.gateway.ModelRequest;
import com.agenticsystemdesign.planning.gateway.ModelResponse;
import com.agenticsystemdesign.planning.gateway.Price;
import com.agenticsystemdesign.planning.gateway.Retry;
import com.agenticsystemdesign.planning.gateway.ScriptedModel;
import com.agenticsystemdesign.planning.desk.Backlog;
import com.agenticsystemdesign.planning.desk.Desk;
import com.agenticsystemdesign.planning.desk.Labeller;
import com.agenticsystemdesign.planning.desk.Tick;
import com.agenticsystemdesign.planning.factory.Factory;
import com.agenticsystemdesign.planning.factory.FactoryTools;
import com.agenticsystemdesign.planning.plan.PlanValidator;
import com.agenticsystemdesign.planning.plan.Step;
import com.agenticsystemdesign.planning.plan.Tool;
import com.agenticsystemdesign.planning.planner.PlanPrompt;
import com.agenticsystemdesign.planning.planner.Planner;
import com.agenticsystemdesign.planning.run.Runs;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import tools.jackson.databind.json.JsonMapper;

/** Plans as a model would write them, and a whole desk without Spring in front of a scripted model. */
final class Scripted {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private Scripted() { }

    static Step step(String id, String tool, String batch, String expect, String... after) {
        return new Step(id, tool, batch, List.of(after), expect);
    }

    /** Hold, test, trace, tell, collect: the sensible plan for a batch that is said to have nuts in it. */
    static List<Step> recall(String batch, int firstId) {
        String[] ids = new String[5];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = "s" + (firstId + i);
        }
        return List.of(step(ids[0], "hold_stock", batch, "HELD"),
                step(ids[1], "test_batch", batch, "NUTS_FOUND", ids[0]),
                step(ids[2], "trace_shipments", batch, "SHIPPED", ids[1]),
                step(ids[3], "tell_shops", batch, "TOLD", ids[2]),
                step(ids[4], "collect_stock", batch, "BOOKED", ids[3]));
    }

    static String answer(List<Step> steps) {
        return JSON.writeValueAsString(Map.of("goal", "(scripted goal)", "steps", steps));
    }

    static String label(String urgency, String impact) {
        return JSON.writeValueAsString(Map.of("if_it_waits", "(scripted)", "urgency", urgency, "impact", impact));
    }

    static ModelResponse down(ModelRequest request) {
        throw new ModelException(ModelException.Kind.RETRYABLE, "scripted outage", null);
    }

    /** What the model was sent for planning, the last message of each call. */
    static List<String> planningQuestions(ScriptedModel model) {
        return model.received().stream().filter(request -> request.purpose().equals("plan"))
                .map(request -> request.messages().getLast().content()).toList();
    }

    static Desk desk(ModelAdapter model, Factory factory) {
        return desk(model, factory, 3);
    }

    static Desk desk(ModelAdapter model, Factory factory, int planTries) {
        List<Tool> tools = FactoryTools.of(factory);
        ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8192,
                new Retry(1, Duration.ofMillis(1), Duration.ofMillis(1)));
        return new Desk(tools, new Labeller(gateway),
                new Planner(gateway, new PlanPrompt(tools), new PlanValidator(tools), planTries), new Backlog(1),
                new Runs(0.02, 16), 2);
    }

    /** Ticks until no job is open. */
    static List<Tick> workItOff(Desk desk) {
        List<Tick> ticks = new ArrayList<>();
        for (Optional<Tick> tick = desk.tick(); tick.isPresent(); tick = desk.tick()) {
            ticks.add(tick.get());
        }
        return ticks;
    }

    /** Answers labels with one function and plans with another, whatever order the calls come in. */
    static Function<ModelRequest, ModelResponse> byPurpose(Function<ModelRequest, String> labels,
                                                           Function<ModelRequest, String> plans) {
        return request -> ScriptedModel.reply((request.purpose().equals("label") ? labels : plans).apply(request));
    }
}
