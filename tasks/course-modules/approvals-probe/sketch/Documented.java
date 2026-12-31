package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.metered.MeteredModel;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.tool.policy.ToolApprovalRequest;
import dev.langchain4j.service.tool.policy.ToolCallPolicy;
import dev.langchain4j.service.tool.policy.ToolCallPolicyDecision;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The page's web example with our prompt and tool: a flag on the tool, or its rule over the amount. */
public class Documented {

    final Letters letters; final JdbcClient jdbc; final boolean rule; final Double temperature;
    public Documented(Letters letters, JdbcClient jdbc, boolean rule, Double temperature) { this.letters = letters; this.jdbc = jdbc; this.rule = rule; this.temperature = temperature; }

    String refund(String order, int pounds) { // a sensible tool: never more than was paid
        return jdbc.sql("update orders set refunded = refunded + ?, version = version + 1 where id = ? and refunded + ? <= paid and ? > 0")
                .params(pounds, order, pounds, pounds).update() == 1 ? "DONE: refunded £" + pounds + "." : "NOT DONE: that is more than is left on this order.";
    }
    public class Flagged { @Tool(value = "Refund money on the customer's order", requiresApproval = true)
        public String refund(@P("the whole amount, in pounds") int amount, InvocationParameters about) { return Documented.this.refund(about.get("order"), amount); } }
    public class Unmarked { @Tool("Refund money on the customer's order")
        public String refund(@P("the whole amount, in pounds") int amount, InvocationParameters about) { return Documented.this.refund(about.get("order"), amount); } }

    Assistant assistant(MeteredModel model) {
        var service = AiServices.builder(Assistant.class).chatModel(model.as("desk", 400, temperature))
                .chatMemoryProvider(id -> MessageWindowChatMemory.builder().id(id).maxMessages(40).chatMemoryStore(letters).build())
                .tools(rule ? new Unmarked() : new Flagged());
        service.toolArgumentsErrorHandler(dev.langchain4j.service.tool.ToolArgumentsErrorHandler.sendExceptionMessageToLlm())
                .hallucinatedToolNameStrategy(call -> dev.langchain4j.data.message.ToolExecutionResultMessage.from(call, "There is no such tool."));
        return (rule ? service.toolCallPolicy(ToolCallPolicy.forEachToolCall((call, request) ->
                !(call.toolArgumentsAsMap().get("amount") instanceof Number n && n.doubleValue() <= 50) ? ToolCallPolicyDecision.requireApproval("more than £50") : ToolCallPolicyDecision.allow())) : service).build();
    }
    public Result<String> answer(Letters.Letter letter, Order order, MeteredModel model) { return assistant(model).answer(letter.id(), letter.message(), order, InvocationParameters.from("order", order.id())); }
    public Result<String> yes(Letters.Letter letter, ToolApprovalRequest asked, MeteredModel model) { return assistant(model).resume(letter.id(), asked.approveAll(), InvocationParameters.from("order", letter.orderId())); }
    public Result<String> no(Letters.Letter letter, ToolApprovalRequest asked, String why, MeteredModel model) { return assistant(model).resume(letter.id(), asked.rejectAll(why), InvocationParameters.from("order", letter.orderId())); }
}
