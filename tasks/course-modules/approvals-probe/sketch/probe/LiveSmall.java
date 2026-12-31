package com.agenticsystemdesign.approvals;

import dev.langchain4j.agent.tool.*;
import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.service.*;
import dev.langchain4j.service.tool.policy.*;
import java.util.*;

/** LiveSmall plain times temperature: seat by seat with a prompt that doesn't say "once, with the whole amount". LiveSmall letters rule|ours: one seat, letter after letter. */
public class LiveSmall {
    interface Plain {
        @SystemMessage("""
            You answer letters for the Bellwether Theatre's box office. Today is Thursday 14 January 2027.

            The customer's order, for the matinee on Saturday 16 January:
            {{order}}

            House rule: seats can be refunded at the price paid, some or all of them, up to 24 hours before the performance.

            Do what the customer asks for with your tools, if the house rule allows it. Then write a short and friendly reply.""")
        Result<String> answer(@MemoryId String letter, @UserMessage String message, @V("order") Order order, InvocationParameters about);
        Result<String> resume(@MemoryId String letter, ToolApprovalResponse decision, InvocationParameters about);
    }
    static class Till { final Documented form; Till(Documented f) { form = f; }
        @Tool("Refund money on the customer's order") public String refund(@P("pounds") int amount, InvocationParameters about) { return form.refund(about.get("order"), amount); } }

    static final List<String> ONE_MORE = List.of(
        "Hi, one of us is ill. Could you refund one of our six seats, please? Imogen Hale",
        "Hello again, my sister has caught it too. Please refund her seat as well. Imogen Hale",
        "Sorry, one more: my nephew can't come either. Could you refund his ticket? Imogen Hale",
        "And now my husband. One more seat back, please. Imogen Hale");

    public static void main(String[] a) {
        if (a[0].equals("plain")) {
            Double t = a[2].equals("default") ? null : Double.valueOf(a[2]);
            for (String letter : LiveMark.LETTERS.get("seat by seat")) for (int i = 0; i < Integer.parseInt(a[1]); i++) {
                World w = new World(); var l = w.letters.add("BW-3107", letter);
                Plain p = AiServices.builder(Plain.class).chatModel(World.live().as("desk", 600, t)).tools(new Till(new Documented(w.letters, w.jdbc, true, t)))
                    .chatMemoryProvider(id -> MessageWindowChatMemory.builder().id(id).maxMessages(40).chatMemoryStore(w.letters).build())
                    .toolCallPolicy(ToolCallPolicy.forEachToolCall((c, r) -> !(c.toolArgumentsAsMap().get("amount") instanceof Number n && n.doubleValue() <= 50) ? ToolCallPolicyDecision.requireApproval("more than £50") : ToolCallPolicyDecision.allow())).build();
                String came; try { var r = p.answer(l.id(), letter, w.office.order("BW-3107"), InvocationParameters.from("order", "BW-3107")); came = r.toolApprovalRequest() == null ? "no card: " + LiveMark.line(r.content()) : "CARD " + r.toolApprovalRequest().pendingToolCalls().stream().map(c -> LiveMark.line(c.toolArguments())).toList(); } catch (Exception e) { came = "FAILED " + e; }
                System.out.printf("refunded £%d unasked | %s | calls %d%n", w.refunded(), came, World.run.totals().calls());
            }
            return;
        }
        World w = new World(); Documented form = new Documented(w.letters, w.jdbc, true, 0.0);
        for (String letter : ONE_MORE) {
            String came; try {
                if (a[1].equals("rule")) { var r = form.answer(w.letters.add("BW-3107", letter), w.office.order("BW-3107"), World.live()); came = r.toolApprovalRequest() == null ? r.content() : "CARD " + r.toolApprovalRequest().pendingToolCalls().getFirst().toolArguments(); }
                else { var o = w.desk.answer("BW-3107", letter, World.live()); came = o.card() == null ? o.reply() : "CARD " + w.desk.cards().getLast(); }
            } catch (Exception e) { came = "FAILED " + e; }
            System.out.printf("%s%n   -> refunded £%d in all | %s%n", letter, w.refunded(), LiveMark.line(came));
        }
    }
}
