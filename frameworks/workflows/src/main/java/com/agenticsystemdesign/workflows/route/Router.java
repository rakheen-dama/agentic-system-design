package com.agenticsystemdesign.workflows.route;

import dev.langchain4j.agentic.Agent;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

/** Lists every team that a message could be for. */
public interface Router {

    String TEAMS = """
            You sort messages for Tidewell Leisure Centre's help desk. The teams:
            - CENTRE_INFO: opening hours, prices and rules; nothing about one member's bookings. \
            e.g. "Is the sauna open on Mondays?"; "How much is a guest pass?"
            - CLASS_BOOKINGS: see or cancel a member's own swimming and fitness classes. \
            e.g. "Which day is my spin class?"; "Please take me out of aqua aerobics."
            - ROOM_HIRE: see or cancel a member's own hired rooms, studios and courts. \
            e.g. "When is my squash court booked?"; "Please cancel the meeting room I hired."
            - PAYMENTS: explain what a member was charged and why. e.g. "What is this £12 charge?"; \
            "Show me my payments for October."
            """;

    @SystemMessage(TEAMS + """
            List every team this message could be for.
            - If it clearly belongs to one team, list only that team.
            - If it doesn't say whether it means a class or a room, list both. A day, or a word like \
            "booking", "session" or "slot", doesn't say which.
            - If no team handles it, return an empty list.
            Answer with JSON only: {"candidates": [...]}""")
    @UserMessage("{{message}}")
    @Agent(name = "router", outputKey = "fits")
    Fits route(@V("message") String message);
}
