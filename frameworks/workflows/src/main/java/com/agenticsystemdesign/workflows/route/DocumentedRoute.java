package com.agenticsystemdesign.workflows.route;

import static com.agenticsystemdesign.workflows.route.Desks.desk;
import static dev.langchain4j.agentic.AgenticServices.agentBuilder;
import static dev.langchain4j.agentic.AgenticServices.conditionalBuilder;
import static dev.langchain4j.agentic.AgenticServices.nonAiAgentBuilder;
import static dev.langchain4j.agentic.AgenticServices.sequenceBuilder;

import com.agenticsystemdesign.workflows.Failures;
import com.agenticsystemdesign.workflows.metered.MeteredModel;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.agentic.UntypedAgent;
import dev.langchain4j.agentic.scope.AgenticScope;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import java.util.function.Predicate;

/**
 * The tutorial's router: one enum value, UNKNOWN among them, and a condition per team. Ours are the desks, and
 * the branch that asks when it says UNKNOWN.
 */
public final class DocumentedRoute {

    public enum Category { CLASS_BOOKINGS, ROOM_HIRE, CENTRE_INFO, PAYMENTS, UNKNOWN }

    public interface OneTeam {
        String PICK = Router.TEAMS + "Categorize the member's message as one of these teams. ";
        String ONE_WORD = "Reply with only one of those words and nothing else.";
    }

    /** The tutorial's sentence about UNKNOWN. */
    public interface Tutorial extends OneTeam {
        @SystemMessage(PICK + "In case it doesn't belong to any of them, categorize it as UNKNOWN. "
                + ONE_WORD)
        @UserMessage("{{message}}")
        @Agent(name = "router", outputKey = "category")
        Category route(@V("message") String message);
    }

    /** The rival: the same form, and the prompt says what is unclear here. */
    public interface Rival extends OneTeam {
        @SystemMessage(PICK + """

                - If it clearly belongs to one team, reply with that team.
                - If it doesn't say whether it means a class or a room, reply UNKNOWN. A day, or a word like \
                "booking", "session" or "slot", doesn't say which.
                - If no team handles it, reply UNKNOWN.
                """ + ONE_WORD)
        @UserMessage("{{message}}")
        @Agent(name = "router", outputKey = "category")
        Category route(@V("message") String message);
    }

    private DocumentedRoute() { }

    static UntypedAgent build(Class<? extends OneTeam> router, MeteredModel model, Centre centre) {
        var classes = desk(Desks.Classes.class, "classes", model, new Desks.CancelClass(centre)).build();
        var rooms = desk(Desks.Rooms.class, "rooms", model, new Desks.CancelRoom(centre)).build();
        var info = desk(Desks.Info.class, "info", model).build();
        var payments = desk(Desks.Payments.class, "payments", model).build();
        var ask = nonAiAgentBuilder(scope -> Fits.NONE.question())
                .name("question").outputKey("reply").build();
        return sequenceBuilder().subAgents(
                agentBuilder(router).chatModel(model.as("router", 100, 0.0)).build(),
                conditionalBuilder()
                        .subAgents(is(Category.CLASS_BOOKINGS), classes)
                        .subAgents(is(Category.ROOM_HIRE), rooms)
                        .subAgents(is(Category.CENTRE_INFO), info)
                        .subAgents(is(Category.PAYMENTS), payments)
                        .subAgents(is(Category.UNKNOWN), ask).build())
                .outputKey("reply").build();
    }

    private static Predicate<AgenticScope> is(Category category) {
        return scope -> scope.readState("category", Category.UNKNOWN) == category;
    }

    public static RouteGraph.Answer run(Class<? extends OneTeam> router, MeteredModel model, String message) {
        Centre centre = new Centre();
        var inputs = RouteGraph.inputs(centre, message);
        return RouteGraph.run(() -> Failures.documented(() -> build(router, model, centre).invoke(inputs)), centre);
    }
}
