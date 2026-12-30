package com.agenticsystemdesign.workflows.route;

import static dev.langchain4j.agentic.AgenticServices.agentBuilder;
import static dev.langchain4j.agentic.AgenticServices.conditionalBuilder;
import static dev.langchain4j.agentic.AgenticServices.nonAiAgentBuilder;
import static dev.langchain4j.agentic.AgenticServices.sequenceBuilder;

import dev.langchain4j.agentic.Agent;
import dev.langchain4j.agentic.UntypedAgent;
import dev.langchain4j.agentic.scope.AgenticScope;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import java.util.function.Predicate;

/** The tutorial's router: one enum value, UNKNOWN among them, and a condition per team. */
public final class DocumentedRoute {

    public enum Category { CLASS_BOOKINGS, ROOM_HIRE, CENTRE_INFO, PAYMENTS, UNKNOWN }

    public interface OneTeam {
        String PICK = Router.TEAMS + "Categorize the member's message as one of these teams. ";

        interface Tutorial extends OneTeam {
            @SystemMessage(PICK + "In case it doesn't belong to any of them, categorize it as UNKNOWN. Reply with only one "
                    + "of those words and nothing else.")
            @UserMessage("{{message}}")
            @Agent(name = "router", outputKey = "category")
            Category route(@V("message") String message);
        }

        interface Fair extends OneTeam {
            @SystemMessage(PICK + "Categorize it as UNKNOWN if none of them handles it, or if more than one of them could. "
                    + "Reply with only one of those words and nothing else.")
            @UserMessage("{{message}}")
            @Agent(name = "router", outputKey = "category")
            Category route(@V("message") String message);
        }

        interface Strongest extends OneTeam {
            @SystemMessage(PICK + """

                    - If it clearly belongs to one team, reply with that team.
                    - If it doesn't say whether it means a class or a room, reply UNKNOWN. A day, or a word like \
                    "booking", "session" or "slot", doesn't say which.
                    - If no team handles it, reply UNKNOWN.
                    Reply with only one of those words and nothing else.""")
            @UserMessage("{{message}}")
            @Agent(name = "router", outputKey = "category")
            Category route(@V("message") String message);
        }
    }

    static UntypedAgent build(Class<? extends OneTeam> router, ChatModel routing, ChatModel model, Centre centre) {
        var classes = agentBuilder(Desks.Classes.class).chatModel(model).tools(new Desks.CancelClass(centre)).build();
        var rooms = agentBuilder(Desks.Rooms.class).chatModel(model).tools(new Desks.CancelRoom(centre)).build();
        var info = agentBuilder(Desks.Info.class).chatModel(model).build();
        var payments = agentBuilder(Desks.Payments.class).chatModel(model).build();
        var ask = nonAiAgentBuilder(scope -> Fits.NONE.question()).name("question").outputKey("reply").build();
        return sequenceBuilder().subAgents(agentBuilder(router).chatModel(routing).build(), conditionalBuilder()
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
}
