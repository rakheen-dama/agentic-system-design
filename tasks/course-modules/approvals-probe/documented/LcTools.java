import dev.langchain4j.agent.tool.*;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageDeserializer;
import dev.langchain4j.data.message.ChatMessageSerializer;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.*;
import dev.langchain4j.service.tool.policy.*;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import dev.langchain4j.test.mock.MockChatModel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** LangChain4j's page "Tool Approval", its web example, with the box office's order in place of the bank. No model. */
public class LcTools {

    interface Assistant {
        Result<String> chat(@MemoryId String id, @UserMessage String message);
        Result<String> resume(@MemoryId String id, ToolApprovalResponse response);
    }

    /** The order, in a file, so that another process sees it: £192 paid, one line for each refund. */
    record Till(Path file) {
        int refunded() throws Exception { return Files.readAllLines(file).stream().mapToInt(Integer::parseInt).sum(); }
        void add(int pounds) throws Exception { Files.writeString(file, pounds + "\n", StandardOpenOption.APPEND); }
    }

    static class Tools {
        final Till till; final long waits;
        Tools(Till till, long waits) { this.till = till; this.waits = waits; }

        @Tool(description = "Refund money on an order", requiresApproval = true)
        String refund(@P(name = "orderId", value = "the order") String orderId, @P(name = "amount", value = "pounds") int amount) throws Exception {
            if (waits > 0) { System.out.println("the tool has started"); Thread.sleep(waits); }
            if (till.refunded() + amount > 192) return "NOT DONE: more than was paid";
            till.add(amount);
            return "Refunded " + amount;
        }

        @Tool("Add a note to an order") String note(@P(name = "text", value = "the note") String text) { return "noted"; }
    }

    /** As the page's JsonChatMemoryStore, but in a file. */
    record Store(Path dir) implements ChatMemoryStore {
        public List<ChatMessage> getMessages(Object id) { try { Path f = dir.resolve(id + ".json"); return Files.exists(f) ? ChatMessageDeserializer.messagesFromJson(Files.readString(f)) : List.of(); } catch (Exception e) { throw new RuntimeException(e); } }
        public void updateMessages(Object id, List<ChatMessage> m) { try { Files.writeString(dir.resolve(id + ".json"), ChatMessageSerializer.messagesToJson(m)); } catch (Exception e) { throw new RuntimeException(e); } }
        public void deleteMessages(Object id) { try { Files.deleteIfExists(dir.resolve(id + ".json")); } catch (Exception e) { throw new RuntimeException(e); } }
    }

    static Assistant app(ChatModel model, Store store, Tools tools) {
        return AiServices.builder(Assistant.class).chatModel(model).tools(tools)
                .chatMemoryProvider(id -> MessageWindowChatMemory.builder().id(id).maxMessages(20).chatMemoryStore(store).build()).build();
    }

    static MockChatModel refunds(int amount) { return MockChatModel.thatCallsTool("refund", Map.of("orderId", "BW-3107", "amount", amount)).thenResponds("Done."); }

    static String run(Callable<Result<String>> call) {
        try { Result<String> r = call.call(); return r.toolApprovalRequest() == null ? "answer: " + r.content() : "asks: " + r.toolApprovalRequest().pendingToolCalls().stream().map(c -> c.toolName() + c.toolArguments()).toList(); }
        catch (ToolApprovalStateException e) { return "REFUSED " + e.kind(); }
        catch (Exception e) { return "REFUSED " + e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()).lines().findFirst().orElse(""); }
    }

    static Path dir; static Till till; static Store store;
    static void fresh() throws Exception { dir = Files.createTempDirectory("lc"); till = new Till(Files.createFile(dir.resolve("till"))); store = new Store(dir); }

    static void say(String what, Object came) throws Exception { System.out.printf("%-58s %s  [refunded £%d]%n", what, came, till.refunded()); }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) { second(args); return; }
        MockChatModel after = MockChatModel.thatResponds("Done.").thenRepeats();
        fresh(); Tools t0 = new Tools(till, 0);
        System.out.println("What the person's screen gets: " + app(refunds(192), store, t0).chat("a", "The whole order, please").toolApprovalRequest().toJson());
        var small = app(refunds(64), store, t0).chat("b", "Two seats").toolApprovalRequest();
        till.add(64);
        say("1. The till refunds £64 for the two seats; then the yes", run(() -> app(after, store, t0).resume("b", small.approveAll())));
        fresh(); Tools t = new Tools(till, 0);
        var card = app(refunds(64), store, t).chat("a", "x").toolApprovalRequest();
        say("2. The amount in the request edited to £6", run(() -> app(after, store, t).resume("a", ToolApprovalRequest.fromJson(card.toJson().replace("\\\"amount\\\":64", "\\\"amount\\\":6")).approveAll())));
        say("   the request of another conversation", run(() -> app(after, store, t).resume("z", card.approveAll())));
        say("3. A new AI Service on the same store, ten days later", run(() -> app(after, store, t).resume("a", card.approveAll())));
        say("   the same yes again", run(() -> app(after, store, t).resume("a", card.approveAll())));
        int twice = 0, yesWins = 0, both = 0;
        for (int i = 0; i < 200; i++) {
            fresh(); Tools u = new Tools(till, 0); var c = app(refunds(64), store, u).chat("a", "x").toolApprovalRequest();
            Assistant one = app(after, store, u), two = app(after, store, u);
            together(() -> run(() -> one.resume("a", c.approveAll())), () -> run(() -> two.resume("a", c.approveAll())));
            if (till.refunded() > 64) twice++;
            fresh(); Tools v = new Tools(till, 0); var d = app(refunds(64), store, v).chat("a", "x").toolApprovalRequest();
            Assistant p = app(after, store, v), q = app(after, store, v);
            var r = together(() -> run(() -> p.resume("a", d.approveAll())), () -> run(() -> q.resume("a", d.rejectAll("no"))));
            if (r.stream().noneMatch(s -> s.startsWith("REFUSED"))) both++;
            if (till.refunded() == 64) yesWins++;
        }
        System.out.println("4. The same yes twice at once, in one process: paid twice in " + twice + " of 200");
        System.out.println("   a yes and a no at once: both accepted in " + both + " of 200, the yes won " + yesWins);
        twice = 0;
        for (int i = 0; i < 5; i++) {
            fresh(); Files.writeString(dir.resolve("card"), app(refunds(64), store, new Tools(till, 0)).chat("a", "x").toolApprovalRequest().toJson());
            long at = System.currentTimeMillis() + 2500;
            Process a = process("yes", dir, at, 0), b = process("yes", dir, at, 0); a.waitFor(); b.waitFor();
            if (till.refunded() > 64) twice++;
        }
        System.out.println("   the same yes twice at once, in two processes on one store: paid twice in " + twice + " of 5");
        fresh(); Files.writeString(dir.resolve("card"), app(refunds(64), store, new Tools(till, 0)).chat("a", "x").toolApprovalRequest().toJson());
        Process p = process("yes", dir, 0, 60_000); var out = p.inputReader(); while (!String.valueOf(out.readLine()).contains("started")) { }
        p.destroyForcibly().waitFor();
        Tools w = new Tools(till, 0); var again = ToolApprovalRequest.fromJson(Files.readString(dir.resolve("card")));
        say("5. Killed between the yes and the money; the yes again", run(() -> app(after, store, w).resume("a", again.approveAll())));
        say("   a new message in that conversation", run(() -> app(after, store, w).chat("a", "Where is my money?")));
        System.out.println("   the store holds: " + store.getMessages("a").stream().map(m -> m.type().toString()).toList());
        fresh(); var waits = app(refunds(64), store, new Tools(till, 0)); waits.chat("a", "x");
        say("   a new message while the question waits", run(() -> waits.chat("a", "And another thing")));
        fresh(); Tools bad = new Tools(till, 0) { @Override @Tool(description = "Refund money on an order", requiresApproval = true) String refund(@P(name = "orderId", value = "the order") String o, @P(name = "amount", value = "pounds") int a) { throw new IllegalStateException("SQL [update orders ...]; lock timeout"); } };
        var ask = app(refunds(64), store, bad).chat("a", "x").toolApprovalRequest(); var reads = MockChatModel.thatResponds("Done.").thenRepeats();
        say("   the tool fails after the yes", run(() -> app(reads, store, bad).resume("a", ask.approveAll())) + "; the model was given: " + ((dev.langchain4j.data.message.ToolExecutionResultMessage) store.getMessages("a").get(2)).text());
        fresh(); Tools s = new Tools(till, 0);
        var call = MockChatModel.toolCall("refund", Map.of("orderId", "BW-3107", "amount", 32));
        var note = MockChatModel.toolCall("note", Map.of("text", "x"));
        say("6. A flag, six refunds of £32 and a note in one answer", run(() -> app(MockChatModel.thatResponds(AiMessage.from(call, call, call, call, call, call, note)).thenResponds("Done."), store, s).chat("a", "x")));
        fresh();
        Assistant ruled = AiServices.builder(Assistant.class).chatModel(MockChatModel.thatResponds(AiMessage.from(call, call, call, call, call, call)).thenResponds("Done."))
                .tools(new Unmarked(till)).chatMemoryProvider(id -> MessageWindowChatMemory.withMaxMessages(20))
                .toolCallPolicy(ToolCallPolicy.forEachToolCall((c, request) -> c.toolArgumentsAsMap().get("amount") instanceof Number n && n.doubleValue() <= 50 ? ToolCallPolicyDecision.allow() : ToolCallPolicyDecision.requireApproval("more than £50"))).build();
        say("7. The page's own rule over the amount, the same six", run(() -> ruled.chat("a", "x")));
        fresh(); Tools n = new Tools(till, 0); var no = app(refunds(192), store, n).chat("a", "x").toolApprovalRequest();
        say("8. A no, and the model asks again for £191", run(() -> app(refunds(191), store, n).resume("a", no.rejectAll("The manager said no."))));
    }

    static class Unmarked {
        final Till till; Unmarked(Till till) { this.till = till; }
        @Tool("Refund money on an order") String refund(@P(name = "orderId", value = "the order") String orderId, @P(name = "amount", value = "pounds") int amount) throws Exception {
            if (till.refunded() + amount > 192) return "NOT DONE: more than was paid";
            till.add(amount); return "Refunded " + amount; }
    }

    static List<String> together(Callable<String> a, Callable<String> b) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CyclicBarrier(2); var f = pool.submit(() -> { gate.await(); return a.call(); }); var g = pool.submit(() -> { gate.await(); return b.call(); });
            return List.of(f.get(), g.get());
        }
    }

    static Process process(String what, Path dir, long at, long waits) throws Exception {
        return new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "-cp", System.getProperty("java.class.path"), "LcTools", what, dir.toString(), "" + at, "" + waits).redirectErrorStream(true).start();
    }

    static void second(String[] args) throws Exception {
        Path dir = Path.of(args[1]); var card = ToolApprovalRequest.fromJson(Files.readString(dir.resolve("card")));
        Assistant app = app(MockChatModel.thatResponds("Done.").thenRepeats(), new Store(dir), new Tools(new Till(dir.resolve("till")), Long.parseLong(args[3])));
        while (System.currentTimeMillis() < Long.parseLong(args[2])) Thread.onSpinWait();
        System.out.println(run(() -> app.resume("a", card.approveAll())));
    }
}
