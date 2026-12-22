package com.agenticsystemdesign.a2a.caterer.a2a;

import java.util.List;
import java.util.Map;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentExtension;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.AgentSkill;
import org.a2aproject.sdk.spec.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.spec.SecurityRequirement;
import org.a2aproject.sdk.spec.TransportProtocol;

/** What the kitchen tells the world about its agent. Nothing in it says how the agent works. */
final class CatererCard {

    /** Our own extension: the specification defines how an agent declares one (4.6), but none that promises this. */
    private static final AgentExtension MESSAGE_ID_ONCE = AgentExtension.builder()
            .uri("https://copperpan.example/a2a/message-id-once/v1").required(false)
            .description("A message id opens at most one task per caller. Sending the same message again returns that "
                    + "task. This holds until the kitchen restarts; holds are lost with it.").build();

    private static final String ORDER_AND_OFFER = """
            Plans a three-course buffet lunch and holds a place for it. Send one message with one JSON data part: \
            {"date": "2027-03-12", "guests": 40, "vegans": 6, "noNuts": true}. A completed task has one artifact with \
            one data part: {"date", "guests", "hold", "lines": [{"course": "starter|main|dessert", "dish", "portions", \
            "vegan", "contains": [celery|egg|fish|gluten|milk|mustard|nuts]}]}. Only a completed task holds a place.""";

    private CatererCard() { }

    static AgentCard at(String url) {
        return AgentCard.builder().name("Copperpan Kitchen").description("Plans and caters event lunches").version("1")
                .supportedInterfaces(List.of(new AgentInterface(TransportProtocol.JSONRPC.asString(), url)))
                .capabilities(AgentCapabilities.builder().streaming(true).pushNotifications(false)
                        .extensions(List.of(MESSAGE_ID_ONCE)).build())
                .securitySchemes(Map.of("bearer", HTTPAuthSecurityScheme.builder().scheme("bearer").build()))
                .securityRequirements(List.of(SecurityRequirement.builder().scheme("bearer", List.of()).build()))
                .defaultInputModes(List.of("application/json")).defaultOutputModes(List.of("application/json"))
                .skills(List.of(AgentSkill.builder().id("event-menu").name("Event menu").description(ORDER_AND_OFFER)
                        .tags(List.of("catering")).build()))
                .build();
    }
}
