package com.agenticsystemdesign.llmfundamentals.gateway;

/** One chat message. The chat format is how the model tells who said what (the "outer loop" of a chat). */
public record Message(Role role, String content) {

    public enum Role { SYSTEM, USER, ASSISTANT }

    public static Message system(String content) {
        return new Message(Role.SYSTEM, content);
    }

    public static Message user(String content) {
        return new Message(Role.USER, content);
    }

    public static Message assistant(String content) {
        return new Message(Role.ASSISTANT, content);
    }
}
