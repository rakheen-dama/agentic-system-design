package com.agenticsystemdesign.approvals;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.*;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.*;
import java.util.*;
import java.util.function.IntFunction;

/** A model that does what it is told and keeps what it was sent. After its turns it writes a letter. */
class Scripted implements ChatModel {
    static final String LETTER = "Dear Imogen.";
    final List<ChatRequest> seen = Collections.synchronizedList(new ArrayList<>()); final IntFunction<AiMessage> turns;
    Scripted(IntFunction<AiMessage> turns) { this.turns = turns; }
    static Scripted of(AiMessage... t) { return new Scripted(i -> i < t.length ? t[i] : AiMessage.from(LETTER)); }
    /** One answer of the model: a refund for each argument, as JSON or as a number. */
    static AiMessage refund(Object... amounts) { return AiMessage.from(Arrays.stream(amounts).map(a -> call("refund", a instanceof String s ? s : "{\"amount\": " + a + "}")).toList()); }
    static ToolExecutionRequest call(String tool, String args) { return ToolExecutionRequest.builder().id("c" + UUID.randomUUID()).name(tool).arguments(args).build(); }
    @Override public ChatResponse doChat(ChatRequest r) {
        int i; synchronized (seen) { i = seen.size(); seen.add(r); }
        AiMessage m = turns.apply(i);
        return ChatResponse.builder().aiMessage(m).tokenUsage(new TokenUsage(10, 10)).finishReason(m.hasToolExecutionRequests() ? FinishReason.TOOL_EXECUTION : FinishReason.STOP).build();
    }
}
