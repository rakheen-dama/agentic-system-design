package com.agenticsystemdesign.workflows;

import static dev.langchain4j.agentic.AgenticServices.*;

import com.agenticsystemdesign.workflows.metered.*;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.agentic.agent.ErrorRecoveryResult;
import dev.langchain4j.guardrail.*;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.*;
import dev.langchain4j.model.chat.response.*;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.service.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** What LangChain4j 1.25.1 does by itself: the claims of the plan's tables, one block each, against stubs. No model. */
public class Defaults {
    public enum Team { CLASSES, ROOMS, UNKNOWN }
    public record Fits(List<Team> candidates) { }
    public interface One { @UserMessage("{{x}}") @Agent(outputKey = "one") Team pick(@V("x") String x); }
    public interface Lists { @UserMessage("{{x}}") @Agent(outputKey = "fits") Fits pick(@V("x") String x); }
    public interface Text { @UserMessage("{{x}}") @Agent(outputKey = "text") String write(@V("x") String x); }
    public interface PerItem { @UserMessage("{{item}}") @Agent String read(@V("item") String item); }
    public interface Remembers { @Agent String go(@MemoryId String id, @V("x") String x); }
    interface Do { Object go() throws Exception; }

    static void show(String name, Do what) {
        String r; try { r = String.valueOf(what.go()); } catch (Throwable t) { StringBuilder b = new StringBuilder("THROWS"); for (Throwable c = t; c != null; c = c.getCause()) b.append(" <- ").append(c.getClass().getSimpleName()); r = b.toString(); }
        System.out.println("  " + name + ": " + P.line(r));
    }
    /** A model that repeats the user's message, slowly enough for two callers to meet. */
    static ChatModel echo(String prefix, AtomicInteger calls) {
        return new ChatModel() { @Override public ChatResponse doChat(ChatRequest q) { calls.incrementAndGet(); try { Thread.sleep(1); } catch (InterruptedException e) { } return ChatResponse.builder().aiMessage(AiMessage.from(prefix + ((dev.langchain4j.data.message.UserMessage) q.messages().getLast()).singleText())).build(); } };
    }

    public static void main(String[] a) throws Exception { try (Stub s = new Stub(null)) {
        ChatModel m = P.model(P.run(), s.url()).as("a", 50, 0.0);
        System.out.println("1. The framework's own parser, no gate");
        for (String reply : List.of("Either {\"candidates\":[\"CLASSES\"]} or {\"candidates\":[\"ROOMS\"]}", "{\"candidates\":[1]}", "{\"candidates\":[null]}", "{\"candidates\":[\"SPA\"]}", "")) { s.answer = x -> Stub.says(reply); show("list, reply " + reply, () -> sequenceBuilder().subAgents(agentBuilder(Lists.class).chatModel(m).build()).outputKey("fits").build().invoke(Map.of("x", "x"))); }
        for (String reply : List.of("ROOMS", "It could be CLASSES or ROOMS.", "SPA", "", "{\"value\":\"ROOMS\"}")) { s.answer = x -> Stub.says(reply); show("one enum value, reply " + reply, () -> sequenceBuilder().subAgents(agentBuilder(One.class).chatModel(P.model(P.run(), s.url()).as("a", 50, 0.0)).build()).outputKey("one").build().invoke(Map.of("x", "x"))); }
        System.out.println("2. Every branch whose condition holds runs; if none holds, nothing does");
        AtomicInteger ran = new AtomicInteger(); var branch = agentAction(z -> ran.incrementAndGet());
        show("two conditions hold", () -> { conditionalBuilder().subAgents(z -> true, branch).subAgents(z -> true, agentAction(z -> ran.incrementAndGet())).build().invoke(Map.of()); return ran.get() + " branches ran"; });
        show("no condition holds", () -> conditionalBuilder().subAgents(z -> false, branch).build().invoke(Map.of()));
        System.out.println("3. A loop that never meets its condition ends without a word");
        s.answer = x -> Stub.says("draft"); show("result after 3 rounds", () -> loopBuilder().subAgents(agentBuilder(Text.class).chatModel(P.model(P.run(), s.url()).as("a", 50, 0.0)).build()).maxIterations(3).exitCondition(z -> false).outputKey("text").build().invoke(Map.of("x", "x")));
        System.out.println("4. An errorHandler counts on the outermost graph only");
        s.answer = x -> x.contains("bad") ? Stub.fails(400) : Stub.says("read"); var three = Executors.newFixedThreadPool(3);
        Do alone = () -> parallelMapperBuilder().subAgents(agentBuilder(PerItem.class).chatModel(P.model(P.run(), s.url()).as("a", 50, 0.0)).build()).itemsProvider("items").executor(three).errorHandler(e -> ErrorRecoveryResult.result("MISSING")).outputKey("all").build().invoke(Map.of("items", List.of("good", "bad", "good")));
        show("the mapper alone", alone);
        show("the same mapper inside a sequence", () -> sequenceBuilder().subAgents(parallelMapperBuilder().subAgents(agentBuilder(PerItem.class).chatModel(P.model(P.run(), s.url()).as("a", 50, 0.0)).build()).itemsProvider("items").executor(three).errorHandler(e -> ErrorRecoveryResult.result("MISSING")).outputKey("all").build()).outputKey("all").build().invoke(Map.of("items", List.of("good", "bad", "good"))));
        System.out.println("5. A repair after an empty first reply");
        for (boolean withText : new boolean[]{true, false}) { s.answer = Stub.inTurn(Stub.says(""), Stub.says("good")); OutputGuardrail g = new OutputGuardrail() { @Override public OutputGuardrailResult validate(OutputGuardrailRequest q) { String t = Objects.requireNonNullElse(q.responseFromLLM().aiMessage().text(), ""); return t.isEmpty() ? reprompt("empty", "again") : withText ? successWith(t, t) : successWithResult(t); } };
            show(withText ? "successWith(text, value)" : "successWithResult(value)", () -> sequenceBuilder().subAgents(agentBuilder(Text.class).chatModel(P.model(P.run(), s.url()).as("a", 50, 0.0)).outputGuardrails(g).build()).outputKey("text").build().invoke(Map.of("x", "x"))); }
        System.out.println("6. The client's timeout of 1 s, and a server that sends its headers and then nothing");
        ChatModel oneSecond = dev.langchain4j.model.ollama.OllamaChatModel.builder().baseUrl(P.hangs("x", "x", ConcurrentHashMap.newKeySet())).modelName("m").think(false).timeout(Duration.ofSeconds(1)).maxRetries(0).build();
        Thread waiting = Thread.ofPlatform().daemon().start(() -> oneSecond.chat("x")); waiting.join(8000); System.out.println("  still waiting after 8 s: " + waiting.isAlive());
        System.out.println("7. One graph shared by two callers, 1,000 calls in all");
        AtomicInteger alice = new AtomicInteger(), ben = new AtomicInteger(); Map<String, ChatModel> models = Map.of("alice", echo("", alice), "ben", echo("", ben)); AtomicInteger wrong = new AtomicInteger();
        ChatModel tellA = echo("alice:", alice), tellB = echo("ben:", ben);
        var shared = sequenceBuilder().subAgents(agentBuilder(Text.class).chatModel(z -> z.readState("who", "").equals("alice") ? tellA : tellB).build()).outputKey("text").build();
        twice(500, who -> { if (!String.valueOf(shared.invoke(Map.of("who", who, "x", "hello"))).startsWith(who)) wrong.incrementAndGet(); }); System.out.println("  chatModel(scope -> ...): " + wrong.getAndSet(0) + " of 1000 calls went to the other caller's model");
        ChatModel same = echo("", alice); var byId = sequenceBuilder(Remembers.class).subAgents(agentBuilder(Text.class).chatModel(same).build()).outputKey("text").build();
        twice(500, who -> { if (!byId.go("one-id", who).equals(who)) wrong.incrementAndGet(); }); System.out.println("  @MemoryId, both with the same id: " + wrong.get() + " of 1000 answers were the other caller's");
        System.exit(0);
    } }
    static void twice(int times, java.util.function.Consumer<String> call) throws Exception { AtomicInteger failed = new AtomicInteger(); try (var two = Executors.newFixedThreadPool(2)) { for (String who : List.of("alice", "ben")) two.submit(() -> { for (int i = 0; i < times; i++) try { call.accept(who); } catch (RuntimeException e) { failed.incrementAndGet(); } }); } if (failed.get() > 0) System.out.println("  (" + failed.get() + " calls failed)"); }
}
