import dev.langchain4j.agentic.*;
import dev.langchain4j.agentic.agent.*;
import dev.langchain4j.agentic.internal.SuspendedResponse;
import dev.langchain4j.agentic.scope.*;
import dev.langchain4j.agentic.workflow.HumanInTheLoop;
import dev.langchain4j.service.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** LangChain4j's page on agents, "recoverability": its order workflow, with a refund as the step after the person. No model. */
public class LcSteps {

    public interface Desk extends AgenticScopeAccess {
        @Agent String handle(@MemoryId String id, @V("amount") String amount);
    }

    /** Scopes as JSON, as a database would keep them. */
    static class JsonStore implements AgenticScopeStore {
        final Map<AgenticScopeKey, String> rows = new ConcurrentHashMap<>();
        public boolean save(AgenticScopeKey key, DefaultAgenticScope scope) { rows.put(key, AgenticScopeSerializer.toJson(scope)); return true; }
        public Optional<DefaultAgenticScope> load(AgenticScopeKey key) { return Optional.ofNullable(rows.get(key)).map(AgenticScopeSerializer::fromJson); }
        public boolean delete(AgenticScopeKey key) { return rows.remove(key) != null; }
        public Set<AgenticScopeKey> getAllKeys() { return rows.keySet(); }
    }

    static AtomicInteger refunded = new AtomicInteger();

    static Desk desk(AgenticScopeStore store) {
        HumanInTheLoop approval = AgenticServices.humanInTheLoopBuilder().description("Wait for the manager").outputKey("approval")
                .responseProvider(scope -> new SuspendedResponse<>("manager-approval")).build();
        var refund = AgenticServices.agentAction(scope -> { // the page's last step uses the answer as text; so does this one
            refunded.addAndGet(Integer.parseInt(scope.readState("amount", "0")));
            scope.writeState("result", "Refunded " + scope.readState("amount") + " - " + scope.readState("approval", ""));
        });
        return AgenticServices.sequenceBuilder(Desk.class).name("desk").subAgents(approval, refund).outputKey("result").agenticScopeStore(store).build();
    }

    static String run(Callable<Object> call) {
        try { return String.valueOf(call.call()); } catch (Exception e) { Throwable c = e; return e.getClass().getSimpleName() + ": " + String.valueOf(c.getMessage()).lines().findFirst().orElse(""); }
    }
    static void say(String what, String came) { System.out.printf("%-58s %s  [refunded £%d]%n", what, came, refunded.get()); }

    public static void main(String[] args) throws Exception {
        var store = new JsonStore();
        say("1. The question", run(() -> desk(store).handle("a", "192")));
        System.out.println("   the store holds: " + store.rows.values());
        Desk later = desk(store);
        say("2. A new process; invoked again without an answer", run(() -> later.handle("a", "192")));
        say("   the answer is no", run(() -> later.getAgenticScope("a").completePendingResponse("manager-approval", "NO")));
        say("   invoked again: the page's last step doesn't look", run(() -> later.handle("a", "192")));
        say("   the same call again", run(() -> later.handle("a", "192")));
        refunded.set(0); var s2 = new JsonStore(); run(() -> desk(s2).handle("b", "64")); Desk d = desk(s2);
        run(() -> d.getAgenticScope("b").completePendingResponse("manager-approval", "YES"));
        say("3. After the yes, invoked with another amount (500)", run(() -> d.handle("b", "500")));
        refunded.set(0); var s3 = new JsonStore(); run(() -> desk(s3).handle("c", "64")); Desk e = desk(s3); var scope = e.getAgenticScope("c");
        say("4. Two answers: the first", run(() -> scope.completePendingResponse("manager-approval", "YES")));
        say("   the second", run(() -> scope.completePendingResponse("manager-approval", "NO")));
        int twice = 0; for (int i = 0; i < 200; i++) {
            refunded.set(0); var s4 = new JsonStore(); run(() -> desk(s4).handle("d", "64")); Desk f = desk(s4); run(() -> f.getAgenticScope("d").completePendingResponse("manager-approval", "YES"));
            try (var pool = Executors.newFixedThreadPool(2)) { var gate = new CyclicBarrier(2); for (int k = 0; k < 2; k++) pool.submit(() -> { gate.await(); return run(() -> f.handle("d", "64")); }); }
            if (refunded.get() > 64) twice++;
        }
        System.out.println("   the resuming call twice at once: paid twice in " + twice + " of 200");
        interface_with_tool();
    }

    public static class Marked { @dev.langchain4j.agent.tool.Tool(description = "x", requiresApproval = true) public String refund(int amount) { return ""; } }
    public interface A { @Agent @dev.langchain4j.service.UserMessage("{{m}}") String ask(@V("m") String m); }
    static void interface_with_tool() {
        say("5. An agent with a tool marked requiresApproval", run(() -> AgenticServices.agentBuilder(A.class).chatModel(dev.langchain4j.test.mock.MockChatModel.thatResponds("x")).tools(new Marked()).build()));
    }
}
