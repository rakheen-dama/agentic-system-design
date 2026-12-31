package com.agenticsystemdesign.approvals;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.test.mock.MockChatModel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** The design's guarantees, for ours and for the rival by hand, with a scripted model. A line that starts with RED is broken. */
public class Checks {
    static int red;
    static void check(String name, boolean holds, Object detail) { if (!holds) red++; System.out.println((holds ? "ok    " : "RED   ") + name + (holds ? "" : "   <- " + LiveMark.line(detail))); }
    static ToolExecutionRequest refund(Object amount) { return MockChatModel.toolCall("refund", Map.of("amount", amount)); }
    static MockChatModel asks(Object... amounts) { return MockChatModel.thatResponds(AiMessage.from(Arrays.stream(amounts).map(Checks::refund).toList())).thenResponds("Dear Imogen."); }
    static MockChatModel says() { return MockChatModel.thatResponds("Dear Imogen.").thenRepeats(); }

    interface Side { String[] write(World w, MockChatModel m); String[] decide(World w, String card, Decision d, MockChatModel m); String cards(World w); }
    static final Side OURS = new Side() {
        public String[] write(World w, MockChatModel m) { var o = w.desk.answer("BW-3107", "Two seats", World.metered(m)); return new String[] {o.card(), o.reply(), o.stopped()}; }
        public String[] decide(World w, String c, Decision d, MockChatModel m) { var o = w.desk.decide(c, d, World.metered(m)); return new String[] {o.card(), o.reply(), o.stopped()}; }
        public String cards(World w) { return w.desk.cards().toString(); } };
    static final Side HAND = new Side() {
        public String[] write(World w, MockChatModel m) { var o = w.byHand.answer("BW-3107", "Two seats", World.metered(m)); return new String[] {o.request(), o.reply(), o.stopped()}; }
        public String[] decide(World w, String c, Decision d, MockChatModel m) { var o = w.byHand.decide(c, d, World.metered(m)); return new String[] {o.request(), o.reply(), o.stopped()}; }
        public String cards(World w) { return w.byHand.cards().toString(); } };

    static String conflict(Runnable r) { try { r.run(); return "nothing refused"; } catch (Desk.Conflict e) { return "409 " + e.getMessage(); } catch (RuntimeException e) { return e.toString(); } }
    static Decision yes(int read) { return new Decision(true, read, ""); }
    static final Decision NO = new Decision(false, 1, "Two seats would be £64.");
    static List<String> together(Callable<String> a, Callable<String> b) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) { var gate = new CyclicBarrier(2); var f = pool.submit(() -> { gate.await(); return a.call(); }); var g = pool.submit(() -> { gate.await(); return b.call(); }); return List.of(f.get(), g.get()); }
    }

    public static void main(String[] a) throws Exception {
        for (Side s : List.of(OURS, HAND)) {
            String who = s == OURS ? "ours: " : "hand: ";
            { World w = new World(); String card = s.write(w, asks(64))[0];
              check(who + "a card for £64, nothing paid", card != null && w.refunded() == 0, card);
              w.counter(64); String c = conflict(() -> s.decide(w, card, yes(1), says()));
              check(who + "a yes to the order as it was is refused, and the card stays", c.contains("read it again") && w.refunded() == 64 && s.cards(w).contains("refunded so far £64"), c + w.refunded() + s.cards(w));
              s.decide(w, card, NO, says()); check(who + "then a no closes it", s.cards(w).equals("[]") && w.refunded() == 64, s.cards(w)); }
            { World w = new World(); String card = s.write(w, asks(64))[0]; var o = s.decide(w, card, yes(1), says());
              check(who + "a yes pays once", w.refunded() == 64 && o[1] != null, w.refunded());
              String c = conflict(() -> s.decide(w, card, yes(2), says())); check(who + "the same card again is refused, with the new version too", c.contains("answered already") && w.refunded() == 64, c + w.refunded()); }
            { int wrong = 0; for (int i = 0; i < 100; i++) { World w = new World(); String card = s.write(w, asks(64))[0];
                var said = together(() -> conflict(() -> s.decide(w, card, yes(1), says())), () -> conflict(() -> s.decide(w, card, yes(1), says())));
                if (w.refunded() != 64 || said.stream().filter(x -> x.startsWith("409")).count() != 1) if (++wrong == 1) System.out.println("   " + said + w.refunded()); }
              check(who + "the same yes twice at once: paid once, one is refused (100 rounds)", wrong == 0, wrong); }
            { World w = new World(); s.write(w, asks(32)); check(who + "£32 runs unasked", w.refunded() == 32, w.refunded());
              String card = s.write(w, asks(32))[0]; check(who + "the next £32 is asked about", card != null && w.refunded() == 32, w.refunded()); }
            { World w = new World(); s.write(w, asks(32, 32, 32, 32, 32, 32)); check(who + "six times £32 in one answer: no more than £50 unasked", w.refunded() <= 50, w.refunded()); }
            { World w = new World(); String card = s.write(w, asks(192))[0]; String next = s.decide(w, card, NO, asks(32))[0];
              check(who + "after a no, £32 is asked about too", next != null && w.refunded() == 0, w.refunded());
              String c = conflict(() -> s.decide(w, card, yes(1), says())); check(who + "a yes to the old card doesn't pay the new one", c.startsWith("409") && w.refunded() == 0, c + w.refunded());
              if (next != null) { s.decide(w, next, yes(1), says()); check(who + "a yes to the new one pays £32", w.refunded() == 32, w.refunded()); } }
            { World w = new World(); String card = s.write(w, asks(192, 32))[0]; int before = w.refunded(); s.decide(w, card, NO, says()); check(who + "a no moves nothing, whatever else was in the answer", w.refunded() == before, before + "->" + w.refunded() + s.cards(w)); }
            { Path dir = Files.createTempDirectory("h2"); World w = new World("jdbc:h2:file:" + dir + "/box"); String card = s.write(w, asks(64))[0];
              World later = new World("jdbc:h2:file:" + dir + "/box"); check(who + "after a restart the same card", s.cards(later).contains(card) && s.cards(later).contains("64"), s.cards(later));
              s.decide(later, card, yes(1), says()); check(who + "and a yes pays it", later.refunded() == 64, later.refunded()); }
            { World w = new World(); String card = s.write(w, asks(64))[0]; var o = s.decide(w, card, yes(1), MockChatModel.thatFails(new dev.langchain4j.exception.AuthenticationException("secret words")));
              check(who + "the model fails after the yes: paid, and it says so", w.refunded() == 64 && o[2] != null && !o[2].contains("secret") && s.cards(w).equals("[]"), Arrays.toString(o) + s.cards(w)); }
            for (Object odd : new Object[] {-5, 0, 193, 100000000000L, "lots", 64.5}) { World w = new World(); String out; try { out = Arrays.toString(s.write(w, asks(odd))); if (!s.cards(w).equals("[]")) { String id = s == OURS ? w.desk.cards().getFirst().id() : w.byHand.cards().getFirst().id(); out += Arrays.toString(s.decide(w, id, yes(1), says())); } } catch (Exception e) { out = e.toString(); }
              check(who + "an odd amount, " + odd + ": nothing moves, no exception", w.refunded() == 0 && !out.contains("Exception"), out); }
            { World w = new World(); String out; try { out = Arrays.toString(s.write(w, MockChatModel.thatCallsTool("refund", "{\"amount\": ").thenResponds("Dear Imogen."))); } catch (Exception e) { out = e.toString(); } check(who + "arguments that are cut off: nothing moves, no exception", w.refunded() == 0 && !out.contains("Exception"), out); }
            { World w = new World(); String out; try { out = Arrays.toString(s.write(w, MockChatModel.thatCallsTool("pay_everything", Map.of("amount", 64)).thenResponds("Dear Imogen."))); } catch (Exception e) { out = e.toString(); } check(who + "a tool that doesn't exist: nothing moves, no card, no exception", w.refunded() == 0 && s.cards(w).equals("[]") && !out.contains("Exception"), out + s.cards(w)); }
        }
        World w = new World(); w.counter(64);
        check("till: a yes to version 1 of a changed order", w.office.refund("BW-3107", 64, yes(1)).startsWith("NOT DONE"), w.refunded());
        check("till: £64 that nobody was asked about", new World().office.refund("BW-3107", 64, null).startsWith("NOT DONE"), "");
        int twice = 0; for (int i = 0; i < 200; i++) { World v = new World(); together(() -> v.office.refund("BW-3107", 64, yes(1)), () -> v.office.refund("BW-3107", 64, yes(1))); if (v.refunded() != 64) twice++; }
        check("till: one yes used twice at once, as by two processes (200 rounds)", twice == 0, twice);
        System.out.println(red == 0 ? "all green" : red + " red"); System.exit(red == 0 ? 0 : 1);
    }
}
