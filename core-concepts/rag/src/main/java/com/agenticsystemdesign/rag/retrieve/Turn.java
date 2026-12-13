package com.agenticsystemdesign.rag.retrieve;

/** One earlier turn of the conversation, as the server stored it (never as the client claims it). */
public record Turn(Role role, String text) {

    public enum Role { USER, ASSISTANT }
}
