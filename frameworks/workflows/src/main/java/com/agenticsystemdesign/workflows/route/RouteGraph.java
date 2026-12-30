package com.agenticsystemdesign.workflows.route;

import static dev.langchain4j.agentic.AgenticServices.agentBuilder;
import static dev.langchain4j.agentic.AgenticServices.conditionalBuilder;
import static dev.langchain4j.agentic.AgenticServices.nonAiAgentBuilder;
import static dev.langchain4j.agentic.AgenticServices.sequenceBuilder;

import com.agenticsystemdesign.workflows.Failures;
import com.agenticsystemdesign.workflows.TextGate;
import com.agenticsystemdesign.workflows.metered.MeteredModel;
import com.agenticsystemdesign.workflows.route.Centre.Kind;
import com.agenticsystemdesign.workflows.route.Fits.Team;
import dev.langchain4j.agentic.UntypedAgent;
import dev.langchain4j.agentic.scope.AgenticScope;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.service.tool.ToolArgumentsErrorHandler;
import dev.langchain4j.service.tool.ToolExecutionErrorHandler;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** The router lists every team that fits. Exactly one: it answers. Otherwise code asks the member. */
public final class RouteGraph {

    /**
     * What the desk did stands beside its words: the words may be missing, or wrong.
     *
     * @param stopped why the work ended early, or null
     */
    public record Answer(String text, List<String> cancelled, String stopped) { }

    static final String SORRY = "Sorry, I couldn't finish this. Please ask at the front desk.";

    private RouteGraph() { }

    static UntypedAgent build(MeteredModel model, Centre centre) {
        var router = agentBuilder(Router.class).chatModel(model.as("router", 100, 0.0))
                .outputGuardrails(new Fits.FitsGate())
                .activationCondition(scope -> !scope.hasState("fits")).build(); // or the member has picked
        var classes = desk(Desks.Classes.class, "classes", model, new Desks.CancelClass(centre));
        var rooms = desk(Desks.Rooms.class, "rooms", model, new Desks.CancelRoom(centre));
        var info = desk(Desks.Info.class, "info", model);
        var payments = desk(Desks.Payments.class, "payments", model);
        var question = nonAiAgentBuilder(scope -> fits(scope).question())
                .name("question").outputKey("reply").build();

        return sequenceBuilder().subAgents(router, conditionalBuilder()
                        .subAgents(only(Team.CLASS_BOOKINGS), classes)
                        .subAgents(only(Team.ROOM_HIRE), rooms)
                        .subAgents(only(Team.CENTRE_INFO), info)
                        .subAgents(only(Team.PAYMENTS), payments)
                        .subAgents(scope -> fits(scope).candidates().size() != 1, question).build())
                .outputKey("reply").build();
    }

    private static Predicate<AgenticScope> only(Team team) {
        return scope -> fits(scope).only(team);
    }

    private static Fits fits(AgenticScope scope) {
        return scope.readState("fits", Fits.NONE);
    }

    /** The framework's own answer to a wrong tool call is an exception. Here the model may correct itself. */
    private static <T> T desk(Class<T> team, String name, MeteredModel model, Object... tools) {
        return agentBuilder(team).chatModel(model.as(name, 300, null)).tools(tools)
                .outputGuardrails(new TextGate())
                .toolArgumentsErrorHandler(ToolArgumentsErrorHandler.sendExceptionMessageToLlm())
                .toolExecutionErrorHandler(ToolExecutionErrorHandler.failInvocationUnlessVisibleToLlm())
                .hallucinatedToolNameStrategy(call ->
                        ToolExecutionResultMessage.from(call, "There is no such tool."))
                .build();
    }

    /** @param choice the team that the member picked after a question, or null */
    public static Answer run(MeteredModel model, String message, Team choice) {
        Centre centre = new Centre();
        Map<String, Object> inputs = inputs(centre, message);
        if (choice != null) {
            inputs.put("fits", new Fits(Set.of(choice)));
        }
        return run(build(model, centre), inputs, centre);
    }

    static Answer run(UntypedAgent graph, Map<String, Object> inputs, Centre centre) {
        try {
            return new Answer((String) graph.invoke(inputs), centre.cancelled(), null);
        } catch (RuntimeException e) { // a bug of ours goes on as it is
            return new Answer(SORRY, centre.cancelled(), Failures.why(e).orElseThrow(() -> e));
        }
    }

    static Map<String, Object> inputs(Centre centre, String message) {
        return new HashMap<>(Map.of("message", message,
                "classes", centre.list(Kind.CLASS), "rooms", centre.list(Kind.ROOM)));
    }
}
