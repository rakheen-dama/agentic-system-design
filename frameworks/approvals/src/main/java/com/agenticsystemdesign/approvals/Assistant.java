package com.agenticsystemdesign.approvals;

import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import dev.langchain4j.service.tool.policy.ToolApprovalResponse;

/** LangChain4j's side: a letter comes in, and a question that waited goes on. */
public interface Assistant {

    @SystemMessage(Prompt.TEXT)
    @UserMessage(Prompt.LETTER)
    Result<String> answer(@MemoryId String letter, @V("message") String message, @V("order") Order order,
                          InvocationParameters about);

    Result<String> resume(@MemoryId String letter, ToolApprovalResponse decision, InvocationParameters about);
}
