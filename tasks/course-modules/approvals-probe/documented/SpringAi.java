import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.messages.*;
import org.springframework.ai.chat.model.*;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.*;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.annotation.Tool;

/** Spring AI's page "Tool Call Confirmation", with the box office's order in place of the flights. The model is a script. */
public class SpringAi {

    static AtomicInteger refunded = new AtomicInteger();

    static class Tools {
        @Tool(description = "Refund money on an order", requiresConfirmation = true)
        String refund(String orderId, int amount) { if (refunded.get() + amount > 192) return "NOT DONE: more than was paid"; refunded.addAndGet(amount); return "Refunded " + amount; }
        @Tool(description = "Add a note") String note(String text) { return "noted"; }
    }
    static class Unmarked {
        @Tool(description = "Refund money on an order")
        String refund(String orderId, int amount) { if (refunded.get() + amount > 192) return "NOT DONE: more than was paid"; refunded.addAndGet(amount); return "Refunded " + amount; }
    }

    static AssistantMessage calls(String... idAndAmount) {
        List<AssistantMessage.ToolCall> calls = new ArrayList<>();
        for (int i = 0; i < idAndAmount.length; i += 2) calls.add(new AssistantMessage.ToolCall(idAndAmount[i], "function", "refund", "{\"orderId\":\"BW-3107\",\"amount\":" + idAndAmount[i + 1] + "}"));
        return AssistantMessage.builder().content("").toolCalls(calls).build();
    }
    static ChatModel script(AssistantMessage... replies) {
        var queue = new ArrayDeque<>(List.of(replies));
        return new ChatModel() {
            public ChatResponse call(Prompt prompt) { return new ChatResponse(List.of(new Generation(queue.isEmpty() ? new AssistantMessage("Done.") : queue.poll()))); }
            public org.springframework.ai.chat.prompt.ChatOptions getOptions() { return ToolCallingChatOptions.builder().build(); }
        };
    }
    static final ToolCallingManager MANAGER = ToolCallingManager.builder().build();
    static ChatClient client(ChatModel model, ToolCallingManager manager, Object tools) {
        return ChatClient.builder(model).defaultAdvisors(ToolCallingAdvisor.builder().toolCallingManager(manager).build()).defaultTools(tools).build();
    }
    static Prompt prompt() { return new Prompt(List.of(new UserMessage("Two seats, please")), ToolCallingChatOptions.builder().toolCallbacks(ToolCallbacks.from(new Tools())).build()); }

    static String run(Callable<Object> call) { try { return String.valueOf(call.call()); } catch (Exception e) { return "REFUSED " + e.getClass().getSimpleName() + ": " + e.getMessage(); } }
    static String results(ToolExecutionResult r) { return ((ToolResponseMessage) r.conversationHistory().getLast()).getResponses().stream().map(x -> x.responseData()).toList().toString(); }
    static void say(String what, String came) { System.out.printf("%-58s %s  [refunded £%d]%n", what, came, refunded.get()); }

    public static void main(String[] args) throws Exception {
        ChatResponse paused = client(script(calls("call_1", "64")), MANAGER, new Tools()).prompt().user("Two seats, please").call().chatResponse();
        say("What the application gets", "waiting " + ToolCallDecisions.awaitingDecision(paused) + " " + paused.getResult().getOutput().getToolCalls());
        ToolCallDecisions yes = ToolCallDecisions.of(ToolCallDecision.allow("call_1"));
        refunded.set(64);
        say("1. The till refunds £64 for the two seats; then the yes", run(() -> results(MANAGER.executeToolCalls(prompt(), paused, yes))));
        refunded.set(0);
        ChatResponse edited = new ChatResponse(List.of(new Generation(calls("call_1", "192"))));
        say("2. The same yes with a reply that says £192", run(() -> results(MANAGER.executeToolCalls(prompt(), edited, yes))));
        refunded.set(0);
        say("   a yes for another call id", run(() -> results(MANAGER.executeToolCalls(prompt(), paused, ToolCallDecisions.of(ToolCallDecision.allow("call_2"))))));
        ChatResponse next = client(script(calls("call_1", "128")), MANAGER, new Tools()).prompt().user("Four seats").call().chatResponse();
        say("   an old yes and a new question with the same id", run(() -> results(MANAGER.executeToolCalls(prompt(), next, yes))));
        refunded.set(0);
        say("3. The yes, and the whole history sent on, as the page does", run(() -> { var r = MANAGER.executeToolCalls(prompt(), paused, yes); return results(r) + ", then " + client(script(), MANAGER, new Tools()).prompt().messages(r.conversationHistory()).call().content(); }));
        say("   the same yes again", run(() -> results(MANAGER.executeToolCalls(prompt(), paused, yes))));
        int twice = 0;
        for (int i = 0; i < 200; i++) {
            refunded.set(0);
            try (var pool = Executors.newFixedThreadPool(2)) { var gate = new CyclicBarrier(2); for (int k = 0; k < 2; k++) pool.submit(() -> { gate.await(); return MANAGER.executeToolCalls(prompt(), paused, yes); }); }
            if (refunded.get() > 64) twice++;
        }
        System.out.println("4. The same yes twice at once: paid twice in " + twice + " of 200");
        refunded.set(0);
        say("5. A flag, six refunds of £32 in one answer", run(() -> "waiting " + ToolCallDecisions.awaitingDecision(client(script(calls("1", "32", "2", "32", "3", "32", "4", "32", "5", "32", "6", "32")), MANAGER, new Tools()).prompt().user("x").call().chatResponse())));
        var ruled = ToolCallingManager.builder().toolCallConfirmationPolicy((call, tool) -> call.name().equals("refund") && Integer.parseInt(call.arguments().replaceAll(".*\"amount\":(\\d+).*", "$1")) > 50).build();
        say("6. The page's own rule over the amount, the same six", run(() -> client(script(calls("1", "32", "2", "32", "3", "32", "4", "32", "5", "32", "6", "32")), ruled, new Unmarked()).prompt().user("x").call().content()));
        refunded.set(-1000); var failing = new Tools() { @Override @Tool(description = "Refund money on an order", requiresConfirmation = true) String refund(String orderId, int amount) { throw new IllegalStateException("SQL [update orders ...]; lock timeout"); } };
        System.out.println("   the tool fails after the yes: " + run(() -> results(MANAGER.executeToolCalls(new Prompt(List.of(new UserMessage("x")), ToolCallingChatOptions.builder().toolCallbacks(ToolCallbacks.from(failing)).build()), paused, yes))));
        refunded.set(0);
        say("7. A no", run(() -> results(MANAGER.executeToolCalls(prompt(), paused, ToolCallDecisions.of(ToolCallDecision.deny("call_1", "The manager said no."))))));
    }
}
