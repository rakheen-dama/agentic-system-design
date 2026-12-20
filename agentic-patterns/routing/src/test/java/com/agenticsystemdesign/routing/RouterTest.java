package com.agenticsystemdesign.routing;

import static com.agenticsystemdesign.routing.ScriptedDesk.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.routing.desk.DeskReply;
import com.agenticsystemdesign.routing.desk.DeskReply.Kind;
import com.agenticsystemdesign.routing.gateway.ModelException;
import com.agenticsystemdesign.routing.gateway.ModelRequest;
import com.agenticsystemdesign.routing.gateway.ScriptedModel;
import com.agenticsystemdesign.routing.gateway.ToolDefinition;
import com.agenticsystemdesign.routing.route.RouteDecision;
import com.agenticsystemdesign.routing.route.RouteDecision.By;
import com.agenticsystemdesign.routing.route.RouteDecision.Clarify;
import com.agenticsystemdesign.routing.route.RouteDecision.Dispatch;
import com.agenticsystemdesign.routing.route.RouteDecision.Why;
import com.agenticsystemdesign.routing.run.Run;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** From a message to a route: rules first, then the model, and code has the last word. */
class RouterTest {

    private final ScriptedDesk desk = new ScriptedDesk();

    @Test
    void aRuleClaimsOnlyAMessageItUnderstandsCompletely() {
        RouteDecision plain = desk.frontDesk.decide(run(), "Cancel RM-118", null, false);

        assertThat(plain).isEqualTo(new Dispatch(desk.routes.find("ROOM_HIRE").orElseThrow(), By.RULE));
        assertThat(desk.model.received()).as("no model was asked").isEmpty();

        for (String message : List.of("If I cancel RM-118, do I get the £24 back?", "Don't cancel RM-118",
                "Cancel RM-118 only if it's free to cancel",
                "Cancel my room CL-207", "Please cancel my class RM-118.")) {
            desk.model.reset();
            desk.model.enqueueReply("{\"candidates\": [\"PAYMENTS\"]}");
            assertThat(desk.frontDesk.decide(run(), message, null, false)).as(message)
                    .isEqualTo(new Dispatch(desk.routes.find("PAYMENTS").orElseThrow(), By.MODEL));
            assertThat(desk.model.received()).extracting(ModelRequest::purpose).containsExactly("router");
        }

        assertThat(desk.frontDesk.decide(run(), "Cancel CL-207", "ROOM_HIRE", false)).as("the member's pick is first")
                .isEqualTo(new Dispatch(desk.routes.find("ROOM_HIRE").orElseThrow(), By.MEMBER));
    }

    @Test
    void aMessageThatFitsOneRouteGetsThatRoutesPromptAndToolsOnly() {
        desk.model.enqueueReply("{\"candidates\": [\"CLASS_BOOKINGS\", \"CLASS_BOOKINGS\"]}") // twice is still one
                .enqueueReply("You have two classes.");

        DeskReply reply = desk.nadia(run(), "Which classes am I in?", null);

        assertThat(reply.route()).isEqualTo("CLASS_BOOKINGS");
        assertThat(reply.by()).isEqualTo(By.MODEL);
        ModelRequest router = desk.model.received().getFirst();
        JsonNode ids = router.responseSchema().at("/properties/candidates/items/enum");
        assertThat(ids.valueStream().map(JsonNode::asString))
                .containsExactly("CENTRE_INFO", "CLASS_BOOKINGS", "ROOM_HIRE", "PAYMENTS");
        assertThat(router.tools()).as("the router can't start anything").isEmpty();

        ModelRequest handler = desk.model.received().getLast();
        assertThat(handler.tools()).extracting(ToolDefinition::name).containsExactly("cancel_class");
        assertThat(handler.think()).isFalse();
        assertThat(handler.maxOutputTokens()).isEqualTo(300);
        assertThat(handler.messages().getFirst().content()).contains("CL-207", "CL-212")
                .as("it can't see her other booking on Thursday").doesNotContain("RM-118");

        desk.nadia(run(), "Which room?", "ROOM_HIRE");
        assertThat(desk.model.received().getLast().messages().getFirst().content()).contains("RM-118")
                .as("another member's").doesNotContain("RM-121");

        desk.nadia(run(), "Why did I pay £60?", "PAYMENTS");
        ModelRequest payments = desk.model.received().getLast();
        assertThat(payments.tools()).extracting(ToolDefinition::name).containsExactly("my_payments");
        assertThat(payments.think()).isTrue();
        assertThat(payments.maxOutputTokens()).isEqualTo(2_048);
    }

    @Test
    void anUnusableRouterAnswerBecomesAQuestionNotADefaultRoute() {
        assertAsksAboutEverything(Why.UNUSABLE_ANSWER, run(),
                model -> model.enqueueReply("{\"candidates\": [\"ROOM_HI"));
        assertAsksAboutEverything(Why.UNUSABLE_ANSWER, run(),
                model -> model.enqueueReply("{\"candidates\": [\"SPA\"]}"));
        assertAsksAboutEverything(Why.UNUSABLE_ANSWER, run(),
                model -> model.enqueueReply("{\"candidates\": [\"ROOM_HIRE\", \"SPA\"]}"));
        assertAsksAboutEverything(Why.NONE_FITS, run(), model -> model.enqueueReply("{\"candidates\": []}"));
        assertAsksAboutEverything(Why.NO_ANSWER, run(), model -> model.respondWith(request -> {
            throw new ModelException(ModelException.Kind.RETRYABLE, "the provider is down", null);
        }));
        assertAsksAboutEverything(Why.NO_ANSWER, new Run("poor", 0.000001, 8), model -> { });

        desk.model.reset();
        desk.model.enqueueReply("{\"choice\": \"SPA\"}");
        assertThat(desk.frontDesk.decide(run(), "Something", null, true)).as("the forced router gets no default either")
                .isEqualTo(new Clarify(desk.routes.all(), Why.UNUSABLE_ANSWER));
    }

    private void assertAsksAboutEverything(Why why, Run run, Consumer<ScriptedModel> script) {
        desk.model.reset();
        script.accept(desk.model);

        DeskReply reply = desk.nadia(run, "Something about Thursday", null);

        assertThat(reply.kind()).isEqualTo(Kind.QUESTION);
        assertThat(run.trace().getLast().data()).as("only an empty list means that nothing fits")
                .containsEntry("why", why.name());
        assertThat(reply.options()).extracting(DeskReply.Option::id)
                .containsExactly("CENTRE_INFO", "CLASS_BOOKINGS", "ROOM_HIRE", "PAYMENTS");
        assertThat(reply.text()).isEqualTo("I can help with opening hours, prices and rules; your class bookings; "
                + "your room hire; or a payment. Which is it?");
        assertThat(desk.model.received()).as("no handler was called").extracting(ModelRequest::purpose)
                .doesNotContain("handler");
    }
}
