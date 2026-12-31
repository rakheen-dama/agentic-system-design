import dev.langchain4j.agentic.*;
import dev.langchain4j.agentic.internal.SuspendedResponse;
import dev.langchain4j.agentic.scope.*;
import dev.langchain4j.agentic.workflow.HumanInTheLoop;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.service.*;
import dev.langchain4j.service.tool.policy.ToolApprovalResponse;
import dev.langchain4j.test.mock.MockChatModel;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** LangChain4j's page on agents, "recoverability": its order workflow with all three steps (validate, ask, ship), a refund in place of the order. No model. */
public class LcSteps {

    public interface Desk extends AgenticScopeAccess { @Agent String handle(@MemoryId String id, @V("order") String amount); }
    /** The return type that the page recommends. */
    public interface Scoped extends AgenticScopeAccess { @Agent ResultWithAgenticScope<String> handle(@MemoryId String id, @V("order") String amount); }

    /** Scopes as JSON, as a database would keep them. */
    static class JsonStore implements AgenticScopeStore {
        final Map<AgenticScopeKey, String> rows = new ConcurrentHashMap<>();
        public boolean save(AgenticScopeKey key, DefaultAgenticScope scope) { rows.put(key, AgenticScopeSerializer.toJson(scope)); return true; }
        public Optional<DefaultAgenticScope> load(AgenticScopeKey key) { return Optional.ofNullable(rows.get(key)).map(AgenticScopeSerializer::fromJson); }
        public boolean delete(AgenticScopeKey key) { return rows.remove(key) != null; }
        public Set<AgenticScopeKey> getAllKeys() { return rows.keySet(); }
    }

    static AtomicInteger refunded = new AtomicInteger();

    static <T> T desk(Class<T> type, AgenticScopeStore store) {
        var validate = AgenticServices.agentAction(scope -> scope.writeState("validated_order", "VALIDATED: " + scope.readState("order", "")));
        HumanInTheLoop gate = AgenticServices.humanInTheLoopBuilder().description("Wait for manager approval on large orders").outputKey("approval")
                .responseProvider(scope -> new SuspendedResponse<>("manager-approval")).build();
        var ship = AgenticServices.agentAction(scope -> {
            String validated = scope.readState("validated_order", ""), approval = scope.readState("approval", "");
            refunded.addAndGet(Integer.parseInt(validated.replaceAll("\\D", ""))); // ours: what the page's text stands for
            scope.writeState("result", "Order " + validated + " - " + approval);
        });
        return AgenticServices.sequenceBuilder(type).name("orders").subAgents(validate, gate, ship).outputKey("result").agenticScopeStore(store).build();
    }

    static String run(Callable<Object> call) {
        try { return String.valueOf(call.call()); } catch (Exception e) { return e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()).lines().findFirst().orElse(""); }
    }
    static void say(String what, String came) { System.out.printf("%-58s %s  [refunded £%d]%n", what, came, refunded.get()); }

    public static void main(String[] args) throws Exception {
        var store = new JsonStore();
        say("1. The question", run(() -> desk(Desk.class, store).handle("a", "64")));
        System.out.println("   the store holds: " + store.rows.values());
        Desk later = desk(Desk.class, store);
        say("2. A new process; invoked again without an answer", run(() -> later.handle("a", "64")));
        say("   the answer is yes", run(() -> later.getAgenticScope("a").completePendingResponse("manager-approval", "YES")));
        say("   invoked again, with another amount (500)", run(() -> later.handle("a", "500")));
        refunded.set(0);
        say("3. The recommended return type: the yes", run(() -> { var r = desk(Scoped.class, new JsonStore()).handle("b", "64"); return "suspended " + r.suspended() + ", then " + r.completePendingResponse("YES").result(); }));
        refunded.set(0);
        say("4. The answer is no: the page's last step runs all the same", run(() -> desk(Scoped.class, new JsonStore()).handle("c", "64").completePendingResponse("NO").result()));
        refunded.set(0); var s3 = new JsonStore(); run(() -> desk(Desk.class, s3).handle("c", "64")); var scope = desk(Desk.class, s3).getAgenticScope("c");
        say("5. Two answers: the first", run(() -> scope.completePendingResponse("manager-approval", "YES")));
        say("   the second", run(() -> scope.completePendingResponse("manager-approval", "NO")));
        for (boolean recommended : new boolean[] {false, true}) { int twice = 0;
            for (int i = 0; i < 200; i++) { refunded.set(0); var s4 = new JsonStore(); Callable<Object> resume;
                if (recommended) { var r = desk(Scoped.class, s4).handle("d", "64"); resume = () -> r.completePendingResponse("YES").result(); }
                else { run(() -> desk(Desk.class, s4).handle("d", "64")); Desk f = desk(Desk.class, s4); run(() -> f.getAgenticScope("d").completePendingResponse("manager-approval", "YES")); resume = () -> f.handle("d", "64"); }
                try (var pool = Executors.newFixedThreadPool(2)) { var gate = new CyclicBarrier(2); for (int k = 0; k < 2; k++) pool.submit(() -> { gate.await(); return run(resume); }); }
                if (refunded.get() > 64) twice++; }
            System.out.println("   the yes twice at once, " + (recommended ? "with the recommended return type" : "as an answer and two resuming calls") + ": paid twice in " + twice + " of 200"); }
        for (Class<?> type : new Class<?>[] {Plain.class, Resumable.class}) say("6. An agent with an approval tool, " + type.getSimpleName(), run(() -> {
            Object agent = AgenticServices.agentBuilder(type).chatModel(MockChatModel.thatCallsTool("refund", Map.of("amount", 64)).thenResponds("Done.")).chatMemory(MessageWindowChatMemory.withMaxMessages(10)).tools(new Marked()).build();
            return agent instanceof Resumable r ? "built, asks, and after the yes: " + r.resume(r.ask("x").toolApprovalRequest().approveAll()).content() : "built"; }));
    }

    public static class Marked { @dev.langchain4j.agent.tool.Tool(description = "x", requiresApproval = true) public String refund(int amount) { return ""; } }
    public interface Plain { @Agent @UserMessage("{{m}}") Result<String> ask(@V("m") String m); }
    public interface Resumable { @Agent @UserMessage("{{m}}") Result<String> ask(@V("m") String m); Result<String> resume(ToolApprovalResponse r); }
}
