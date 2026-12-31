package com.agenticsystemdesign.approvals;

import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import dev.langchain4j.service.tool.policy.ToolApprovalResponse;

public interface Assistant {

    String PROMPT = """
            You answer letters for the Bellwether Theatre's box office.

            The customer's order, for the matinee on Saturday 16 January:
            {{order}}

            House rule: seats can be refunded at the price paid, some or all of them.

            - If the customer asks for money back, call the tool refund, once, with the whole amount.
            - Then write your reply to the customer, short and friendly. It says only what the tool's result says.
            - A result that starts with NOT DONE means that no money was refunded now. Say so, with the reason in the result and no other.""";

    @SystemMessage(PROMPT)
    Result<String> answer(@MemoryId String letter, @UserMessage String message, @V("order") Order order,
                          InvocationParameters about);

    Result<String> resume(@MemoryId String letter, ToolApprovalResponse decision, InvocationParameters about);
}
