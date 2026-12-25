package com.agenticsystemdesign.promptchaining.check;

import java.util.Map;

/**
 * What the versions without gates hand over: whatever the model wrote.
 *
 * @param factsReply the reply with maker and year in it, as the model wrote it
 */
public record UncheckedAnswer(String factsReply, Map<TextKind, String> texts) {

    public FactSheet facts() {
        return FactSheet.read(factsReply);
    }
}
