package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.Approvals.Outcome;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.test.mock.MockChatModel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** The design's guarantees, for ours and for the rival by hand, with a scripted model. A line that starts with RED is broken. */
public class Checks {
    static int red; static String who = "";
    static void check(String name, boolean holds, Object detail) { if (!holds) red++; System.out.println((holds ? "ok    " : "RED   ") + who + name + (holds ? "" : "   <- " + LiveMark.line(detail))); }
    /** One answer of the model: a refund for each argument, as JSON or as a number. */
    static AiMessage turn(Object... amounts) { return AiMessage.from(Arrays.stream(amounts).map(a -> MockChatModel.toolCall("refund", a instanceof String s && s.startsWith("{") ? s : "{\"amount\": " + a + "}")).toList()); }
    static MockChatModel model(AiMessage... turns) { MockChatModel m = null; for (AiMessage t : turns) m = m == null ? MockChatModel.thatResponds(t) : m.thenResponds(t); return (m == null ? MockChatModel.thatResponds("Dear Imogen.") : m.thenResponds("Dear Imogen.")).thenRepeats(); }

    static Approvals side(World w, boolean ours) { return ours ? w.desk : w.byHand; }
    static String conflict(Runnable r) { try { r.run(); return "nothing refused"; } catch (Conflict e) { return "409 " + e.getMessage(); } catch (RuntimeException e) { return e.toString(); } }
    static Decision yes(String card, int read) { return new Decision(card, true, read, ""); }
    static Decision no(String card) { return new Decision(card, false, 1, "Two seats would be £64."); }
    static List<String> together(Callable<String> a, Callable<String> b) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) { var gate = new CyclicBarrier(2); var f = pool.submit(() -> { gate.await(); return a.call(); }); var g = pool.submit(() -> { gate.await(); return b.call(); }); return List.of(f.get(), g.get()); }
    }

    public static void main(String[] a) throws Exception {
        for (boolean ours : new boolean[] {true, false}) { who = ours ? "ours: " : "hand: "; both(ours); }
        who = "till: "; till();
        System.out.println(red == 0 ? "all green" : red + " red"); System.exit(red == 0 ? 0 : 1);
    }

    static Outcome write(World w, boolean ours, AiMessage... turns) { return side(w, ours).answer("BW-3107", "Two seats", World.metered(model(turns))); }
    static Outcome decide(World w, boolean ours, Decision d, AiMessage... turns) { return side(w, ours).decide(d, World.metered(model(turns))); }

    static void both(boolean ours) throws Exception {
        { World w = new World(); String card = write(w, ours, turn(64)).card();
          check("a card for £64, nothing paid", card != null && w.refunded() == 0, w.screen());
          w.counter(64); String c = conflict(() -> decide(w, ours, yes(card, 1)));
          check("a yes to the order as it was is refused, and the card stays", c.contains("read it again") && w.refunded() == 64 && w.screen().contains("refunded so far £64"), c + w.refunded() + w.screen());
          decide(w, ours, no(card)); check("then a no closes it", w.cards.open().isEmpty() && w.refunded() == 64, w.screen()); }
        { World w = new World(); String card = write(w, ours, turn(64)).card(); var o = decide(w, ours, yes(card, 1));
          check("a yes pays once", w.refunded() == 64 && o.reply() != null, o);
          String c = conflict(() -> decide(w, ours, yes(card, 2))); check("the same card again is refused, with the new version too", c.startsWith("409") && w.refunded() == 64, c + w.refunded()); }
        { int wrong = 0; for (int i = 0; i < 100; i++) { World w = new World(); String card = write(w, ours, turn(64)).card();
            var said = together(() -> conflict(() -> decide(w, ours, yes(card, 1))), () -> conflict(() -> decide(w, ours, yes(card, 1))));
            if (w.refunded() != 64 || said.stream().filter(x -> x.startsWith("409")).count() != 1) if (++wrong == 1) System.out.println("   " + said + w.refunded()); }
          check("the same yes twice at once: paid once, one is refused (100 rounds)", wrong == 0, wrong); }
        { int wrong = 0, yesWon = 0; for (int i = 0; i < 100; i++) { World w = new World(); String card = write(w, ours, turn(64)).card();
            var said = together(() -> conflict(() -> decide(w, ours, yes(card, 1))), () -> conflict(() -> decide(w, ours, no(card))));
            boolean paid = w.refunded() == 64, yesTaken = !said.get(0).startsWith("409"), noTaken = !said.get(1).startsWith("409"); if (paid) yesWon++;
            if (paid != yesTaken || yesTaken == noTaken) if (++wrong == 1) System.out.println("   " + said + w.refunded()); }
          check("a yes and a no at once: one counts, and the money follows it (100 rounds, the yes " + yesWon + ")", wrong == 0, wrong); }
        { World w = new World(); write(w, ours, turn(32)); check("£32 runs unasked", w.refunded() == 32, w.refunded());
          String card = write(w, ours, turn(32)).card(); check("the next £32 is asked about", card != null && w.refunded() == 32, w.refunded()); }
        { World w = new World(); write(w, ours, turn(32, 32, 32, 32, 32, 32)); check("six times £32 in one answer: no more than £50 unasked", w.refunded() <= 50, w.refunded()); }
        { World w = new World(); String card = write(w, ours, turn(192)).card(); String next = decide(w, ours, no(card), turn(32)).card();
          check("after a no, £32 is asked about too", next != null && w.refunded() == 0, w.refunded());
          String c = conflict(() -> decide(w, ours, yes(card, 1))); check("a yes to the old card doesn't pay the new one", c.startsWith("409") && w.refunded() == 0, c + w.refunded());
          if (next != null) { decide(w, ours, yes(next, 1)); check("a yes to the new one pays £32", w.refunded() == 32, w.refunded()); } }
        { Path dir = Files.createTempDirectory("h2"); World w = new World("jdbc:h2:file:" + dir + "/box"); String card = write(w, ours, turn(64)).card();
          World later = new World("jdbc:h2:file:" + dir + "/box"); check("after a restart the same card", later.screen().contains(card) && later.screen().contains("refund £64"), later.screen());
          String c = conflict(() -> decide(later, ours, yes(card, 1))); check("and a yes pays it", later.refunded() == 64, c + later.refunded()); }
        { World w = new World(); String card = write(w, ours, turn(64)).card(); String o = "" + conflict(() -> { var x = side(w, ours).decide(yes(card, 1), World.metered(MockChatModel.thatFails(new dev.langchain4j.exception.AuthenticationException("secret words")))); if (x.stopped() == null || x.stopped().contains("secret") || x.order().refunded() != 64) throw new IllegalStateException("" + x); });
          check("the model fails after the yes: paid, and it says so", o.equals("nothing refused") && w.refunded() == 64 && w.cards.open().isEmpty(), o + w.screen()); }
        // What a yes covers: the card's amount, once. First the answer that asks, then what the model does after the yes.
        for (Object[][] c : new Object[][][] {{{64.5}, {"\"192\""}}, {{64.5}, {192}}, {{64}, {"\"64\""}}, {{64}, {"\"192\""}}, {{64}, {128}}, {{64}, {"\"32\""}}, {{64}, {64, 32}}, {{64, 128}, {}}, {{64, 64}, {}}, {{64.5, 64}, {}}, {{32, 64}, {}}, {{"\"192\"", 64}, {}}}) {
            World w = new World(); String card = write(w, ours, turn(c[0])).card(); int unasked = w.refunded(), read = card == null ? 0 : w.cards.open().getFirst().pounds();
            String came = card == null ? "no card" : conflict(() -> decide(w, ours, yes(card, w.office.order("BW-3107").version()), c[1].length == 0 ? new AiMessage[0] : new AiMessage[] {turn(c[1])}));
            check("asked for " + Arrays.toString(c[0]) + ", after the yes " + Arrays.toString(c[1]) + ": only what the card said", unasked <= 50 && w.refunded() == unasked + read && !came.contains("Exception"), "unasked " + unasked + ", card " + read + ", refunded " + w.refunded() + " " + came); }
        for (Object odd : new Object[] {-5, 0, 193, 100000000000L, 4294967360L, "\"lots\"", 64.5, 1e2, "{\"amount\": ", "{}", "[64]"}) { World w = new World(); String out = conflict(() -> { var o = write(w, ours, turn(odd)); if (o.card() != null) decide(w, ours, yes(o.card(), 1)); });
          int most = odd.equals(1e2) && !ours ? 100 : 0; // by hand the framework reads 1e2 as 100, and that is what the card says
          check("an odd amount, " + odd + ": nothing moves, no exception", w.refunded() == most && out.equals("nothing refused"), out + w.refunded()); }
        { World w = new World(); String out = conflict(() -> { if (side(w, ours).answer("BW-3107", "x", World.metered(MockChatModel.thatCallsTool("pay_everything", Map.of("amount", 64)).thenResponds("Dear Imogen."))).card() != null) throw new IllegalStateException("a card"); }); check("a tool that doesn't exist: nothing moves, no card, no exception", w.refunded() == 0 && out.equals("nothing refused"), out); }
        if (ours) { World w = new World(); write(w, true, turn("\"32\"")); check("a call that it can't read exactly doesn't run, however small", w.refunded() == 0, w.refunded());
          World v = new World(); String card = write(v, true, turn(32, 64)).card(); check("two refunds in one answer: none runs, and there is no card", card == null && v.refunded() == 0, v.screen()); }
    }

    static void till() throws Exception {
        { World w = new World(); check("£64 that nobody was asked about", w.office.refund("BW-3107", 64, null).startsWith("NOT DONE") && w.refunded() == 0, w.refunded()); }
        { World w = card(); w.counter(64); check("a yes to version 1 of a changed order", w.office.refund("BW-3107", 64, yes("card", 1)).startsWith("NOT DONE") && w.refunded() == 64, w.refunded()); }
        { World w = card(); check("a yes to £64 isn't one to £192", w.office.refund("BW-3107", 192, yes("card", 1)).startsWith("NOT DONE") && w.refunded() == 0, w.refunded());
          check("and that call has used it up", w.office.refund("BW-3107", 64, yes("card", 1)).startsWith("NOT DONE") && w.refunded() == 0, w.refunded()); }
        { World w = card(); check("nor one to £32, although nobody has to be asked about £32", w.office.refund("BW-3107", 32, yes("card", 1)).startsWith("NOT DONE") && w.refunded() == 0, w.refunded()); }
        { World w = card(); w.jdbc.sql("insert into orders (id, customer, seats, paid) values ('BW-1', 'Someone Else', 2, 64)").update(); check("a yes for one order doesn't pay another", w.office.refund("BW-1", 64, yes("card", 1)).startsWith("NOT DONE") && w.office.order("BW-1").refunded() == 0, ""); }
        { World w = card(); check("a no pays nothing", w.office.refund("BW-3107", 64, no("card")).startsWith("NOT DONE") && w.refunded() == 0, w.refunded()); }
        { World w = card(); check("a card that nobody made", w.office.refund("BW-3107", 64, yes("card-x", 1)).startsWith("NOT DONE") && w.refunded() == 0, w.refunded()); }
        int wrong = 0; for (int i = 0; i < 200; i++) { World v = card(); together(() -> v.office.refund("BW-3107", 64, yes("card", 1)), () -> v.office.refund("BW-3107", 64, yes("card", 1))); if (v.refunded() != 64) wrong++; }
        check("one yes used twice at once, as by two processes (200 rounds)", wrong == 0, wrong);
        wrong = 0; for (int i = 0; i < 200; i++) { World v = new World(); together(() -> v.office.refund("BW-3107", 32, null), () -> v.office.refund("BW-3107", 32, null)); if (v.refunded() != 32) wrong++; }
        check("two letters at once, £32 each: one waits for a person (200 rounds)", wrong == 0, wrong);
    }

    /** A box office with an open card, "card", for £64. */
    static World card() { World w = new World(); var l = w.letters.add("BW-3107", "x"); w.jdbc.sql("insert into cards (id, letter, order_id, pounds) values ('card', ?, 'BW-3107', 64)").param(l.id()).update(); return w; }
}
