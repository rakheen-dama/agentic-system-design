package com.agenticsystemdesign.approvals;

import static com.agenticsystemdesign.approvals.Scripted.refund;
import static com.agenticsystemdesign.approvals.World.ORDER;
import com.agenticsystemdesign.approvals.Approvals.Outcome;
import dev.langchain4j.data.message.AiMessage;
import java.nio.file.*;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.*;

/** The guarantees of the plan's section 6, for ours and for the rival, with a scripted model. A line that starts with RED is broken. */
public class Checks {
    static final String CHANGED = "Nothing was refunded now: the order has changed since a colleague looked at it.", PAID = "£64 was refunded.";
    static int red, all; static String form = "";
    static void check(String name, boolean holds, Object detail) { all++; if (!holds) red++; System.out.println((holds ? "ok    " : "RED   ") + form + ": " + name + (holds ? "" : "   <- " + String.valueOf(detail).replaceAll("\\s+", " "))); }

    static Decision yes(String card, int read) { return new Decision(card, true, read, null); }
    static Decision no(String card) { return new Decision(card, false, 1, "Two seats would be £64."); }
    static Outcome write(World w, Object... amounts) { return w.write(form, ORDER, "Two seats", World.metered(amounts.length == 0 ? Scripted.of() : Scripted.of(refund(amounts)))); }
    static Outcome click(World w, Decision d, AiMessage... turns) { return w.click(d, World.metered(Scripted.of(turns))); }
    /** "409 ...", the answer, or what else came out. */
    static String said(Callable<?> c) { try { return String.valueOf(c.call()); } catch (Conflict e) { return "409 " + e.getMessage(); } catch (Throwable e) { return "THROWN " + e; } }

    /** Holds a row until as many others wait for it as are started here, then lets them go. So the collision is forced, not hoped for. */
    static List<String> collide(World w, String hold, Callable<?>... others) throws Exception {
        try (Connection c = w.data.getConnection(); var pool = Executors.newCachedThreadPool()) {
            c.setAutoCommit(false); c.createStatement().execute(hold); List<Future<String>> all = new ArrayList<>();
            int waiting = 0; for (var o : others) { all.add(pool.submit(() -> said(o))); waiting++; long end = System.nanoTime() + 250_000_000L;
                while (System.nanoTime() < end) try (var r = w.jdbc.sql("select count(*) from information_schema.sessions where blocker_id is not null").query(Integer.class).stream()) { if (r.findFirst().orElse(0) >= waiting) break; } }
            c.commit(); List<String> out = new ArrayList<>(); for (var f : all) out.add(f.get()); return out;
        }
    }
    static final String HOLD_ORDER = "update orders set seats = seats where id = 'BW-3107'", HOLD_CARDS = "update cards set asks = asks";

    public static void main(String[] a) throws Exception {
        page();
        for (String f : new String[] {"ours", "by-hand"}) { form = f; both(); }
        form = "all"; common();
        System.out.println(red == 0 ? "all green, " + all + " checks" : red + " red"); System.exit(red == 0 ? 0 : 1);
    }

    static void page() {
        form = "page"; World w = new World(); String card = write(w, 64).card(); int read = w.version(); w.office.counter(ORDER, 64); click(w, yes(card, read));
        check("the failure: £128 on a yes to £64, after the counter paid the £64", w.refunded() == 128, w.refunded());
    }

    static void both() throws Exception {
        boolean ours = form.equals("ours");
        for (int pounds : new int[] {1, 32, 64, 192}) { World w = new World(); Outcome o = write(w, pounds); check("1 a refund of £" + pounds + " is asked, and nothing is paid", o.card() != null && w.refunded() == 0 && w.screen().getFirst().asks().equals("refund {amount=" + pounds + "}"), o); }
        { World w = new World(); Outcome o = write(w); check("1 a letter that wants no refund gets a reply and no card", o.card() == null && o.draft().equals(Scripted.LETTER) && w.screen().isEmpty(), o); }

        { World w = new World(); String card = write(w, 64).card(); int read = w.version(); w.office.counter(ORDER, 64); Outcome o = click(w, yes(card, read));
          check("2 a yes to the order as it was pays nothing, and the answer says why", w.refunded() == 64 && ("" + o.result()).startsWith(CHANGED) && o.stopped() == null, o); }
        for (String[] who : new String[][] {{ORDER, "Imogen Hale"}, {World.OTHER, "Someone Else"}}) { World w = new World(); w.office.counter(World.OTHER, 1); var model = Scripted.of(refund(32)); w.write(form, who[0], "Letter for " + who[0], World.metered(model)); var s = w.screen().getFirst();
          check("1 the model and the person read the order of this letter, and the person the letter: " + who[0], model.seen.getFirst().messages().toString().contains(who[1]) && s.order().equals(w.office.order(who[0])) && s.letter().equals("Letter for " + who[0]), s + "" + model.seen); }
        { World w = new World(); String card = write(w, 64).card(); int read = w.version(); w.office.counter(ORDER, 1); check("2 a refund of £1 at the counter is a new version", w.version() == read + 1, w.version());
          Outcome o = click(w, yes(card, w.version() + 1)); check("2 a yes to a version that doesn't exist yet pays nothing", w.refunded() == 1, o); }
        { World w = new World(); String one = write(w, 64).card(), two = write(w, 32).card(); click(w, yes(one, 1)); check("4 what the till did stands on its own card only", PAID.equals(w.cards.find(one).result()) && w.cards.find(two).result() == null, w.cards.find(two)); }
        { World w = new World(); w.office.counter(ORDER, 64); Outcome o = w.write(form, ORDER, "x", World.metered(Scripted.of(AiMessage.from("Dear Imogen, I have processed your refund of £64."))));
          check("1 a draft that claims a refund stands under a line of ours, also when the order seems to agree", o.draft().contains("processed") && o.money().equals("This letter moved no money. No refund was asked for. Refunded so far: £64."), o + o.money()); }
        { World w = new World(); Outcome o = write(w, 64); check("1 while a card waits, that line doesn't say that nothing was asked", o.draft() == null && o.money().equals("This letter moved no money. Refunded so far: £0."), o + o.money()); }
        for (String words : new String[] {"{\"amount\": \"64, agreed with the manager\"}", "{\"amount\": 64.5}", "{\"amount\": \"lots\"}"}) { World w = new World(); Outcome o = write(w, words); check("3 an amount that the tool can't read makes no card: " + words, o.card() == null && w.cards.waiting().isEmpty() && o.stopped() != null && !o.toString().contains("agreed"), o); }
        { World w = new World(); write(w, "{\"amount\": 192, \"note\": \"only £32, agreed\"}"); check("3 the model can't write anything else on the card", w.screen().getFirst().asks().equals("refund {amount=192}"), w.screen()); }
        { World w = new World(); String one = write(w, 64).card(), two = write(w, 64).card(); Outcome o = click(w, yes(one, 1)), p = click(w, yes(two, 1));
          check("2 two letters, two cards, both read before anything was paid: the second yes is refused", w.refunded() == 64 && ("" + o.result()).equals(PAID) && ("" + p.result()).startsWith(CHANGED), p); }
        { World w = new World(); String card = write(w, 64).card();
          var came = collide(w, "update orders set refunded = refunded + 64, version = version + 1 where id = 'BW-3107'", () -> click(w, yes(card, 1)));
          check("2 the counter pays while the yes waits for the order's row", w.refunded() == 64 && came.getFirst().contains(CHANGED), came); }
        { World w = new World(); String card = write(w, 64).card(); click(w, yes(card, 1)); String other = w.write(form, World.OTHER, "x", World.metered(Scripted.of(refund(32)))).card(); click(w, yes(other, 1));
          check("2 a yes pays on its letter's order and on no other", w.office.order(World.OTHER).refunded() == 32 && w.refunded() == 64, w.office.order(World.OTHER)); }
        for (int pounds : new int[] {-5, 0, 129}) { World w = new World(); w.office.counter(ORDER, 64); String card = write(w, pounds).card(); Outcome o = click(w, yes(card, 2)); check("3 £64 of £192 are refunded: a yes to £" + pounds + " pays nothing and says so", w.refunded() == 64 && ("" + o.result()).contains("can't be refunded on this order"), o); }

        { World w = new World(); String card = write(w, 64).card(); Outcome o = click(w, yes(card, 1)); String again = said(() -> click(w, yes(card, 2)));
          check("3 a yes pays what is on the card, and the answer says so", w.refunded() == 64 && ("" + o.result()).equals(PAID) && o.order().refunded() == 64 && o.card() == null, o);
          check("3 the same card again is refused, with the new version too", again.startsWith("409") && w.refunded() == 64, again); }
        { World w = new World(); String card = write(w, 64).card(); var came = collide(w, HOLD_CARDS, () -> click(w, yes(card, 1)), () -> click(w, yes(card, 1)));
          check("3 two clicks at once: one counts, the other gets a 409", w.refunded() == 64 && came.stream().filter(s -> s.startsWith("409")).count() == 1 && came.stream().filter(s -> s.contains(PAID)).count() == 1, came); }
        for (boolean yesFirst : new boolean[] {true, false}) { World w = new World(); String card = write(w, 64).card(); Callable<?> y = () -> click(w, yes(card, 1)), n = () -> click(w, no(card));
          var came = collide(w, HOLD_CARDS, yesFirst ? y : n, yesFirst ? n : y); String yes = came.get(yesFirst ? 0 : 1), no = came.get(yesFirst ? 1 : 0); boolean paid = w.refunded() == 64;
          check("3 a yes and a no at once, " + (yesFirst ? "the yes" : "the no") + " first: one counts, and the money follows it", paid == yes.contains(PAID) && paid == no.startsWith("409") && paid != yes.startsWith("409"), came + " £" + w.refunded()); }
        { World w = new World(); String card = write(w, 64).card(); var model = Scripted.of(refund(64)); Outcome o = w.click(yes(card, 1), World.metered(model)); check("3 a yes needs no model: none is called, and none can ask for more", model.seen.isEmpty() && w.refunded() == 64 && o.card() == null && w.screen().isEmpty(), o); }
        for (Object[] two : new Object[][] {{64, 128}, {64, 64}, {193, 64}}) { World w = new World(); write(w, two); var shown = w.screen(); List<String> came = new ArrayList<>(); for (var c : shown) came.add(click(w, yes(c.card(), 1)).result()); String asks = shown.toString(), results = String.join(" ", came);
          check("3 two refunds in one answer, " + Arrays.toString(two) + ": both are shown, one is paid, and the answer says which", w.refunded() == 64 && asks.contains("amount=" + two[0]) && asks.contains("amount=" + two[1]) && results.contains(PAID) && results.contains("Nothing was refunded now"), shown.size() + " " + asks + results); }
        for (Object odd : new Object[] {-5, 0, 193, 100000000000L, 4294967360L, 64.5, 64.0, "{\"amount\": \"192\"}", "{\"amount\": \"lots\"}", "{\"amount\": ", "{}", "[64]", "{\"amount\": [64]}", "{\"amount\": null}", "{\"amount\": 1e999}", "{\"amount\": true}", "{\"amount\": \" 64 \"}", "{\"amount\": 6.4e1}", "null", "", "{\"amount\": 64} {\"amount\": 192}", "{\"amount\": 64,}", "\"{}\"", "{\"arg0\": 32, \"amount\": 64}", "{\"amount\": 64, \"amount\": 192}", "{\"amount\": 64, \"read\": 9}"}) {
          World w = new World(); String came = said(() -> { Outcome o = write(w, odd); if (w.refunded() != 0) return "PAID UNASKED"; if (o.card() == null) return "no card"; String asks = w.screen().getFirst().asks(); Outcome p = click(w, yes(o.card(), 1));
            boolean told = p.result() == null ? p.stopped() != null && w.refunded() == 0 : ("" + p.result()).contains("Nothing was refunded now") == (w.refunded() == 0); return !told ? "NOT TOLD " + p : w.refunded() == 0 ? "nothing" : asks.replaceAll("\\.0|,? ?(read=9|arg0=32)(, )?|(?<==) | (?=})", "").equals("refund {amount=" + w.refunded() + "}") ? "as on the card" : "OTHER THAN THE CARD " + asks + w.refunded(); });
          check("3 an odd amount, " + odd + ": nothing, or what the card says", List.of("no card", "nothing", "as on the card").contains(came), came); }
        { World w = new World(); Outcome o = w.write(form, ORDER, "x", World.metered(Scripted.of(AiMessage.from(List.of(Scripted.call("pay_everything", "{\"amount\": 64}")))))); check("3 a tool that doesn't exist: nothing moves", w.refunded() == 0, o); }

        { World w = new World(); String card = write(w, 64).card(); var model = Scripted.of(); String came = "" + locked(w, () -> w.click(yes(card, 1), World.metered(model)));
          check("4 the till fails after a yes: nothing paid, no reply, and the answer says that something failed", w.refunded() == 0 && came.contains("result=null") && came.contains("stopped=something failed"), came);
          check("4 no text of the error reaches the model or the caller", !(came + model.seen).matches("(?s).*(PreparedStatement|SQL|Timeout trying).*"), came + model.seen);
          var left = w.screen(); String again = said(() -> click(w, yes(card, 1)));
          if (ours) { check("4 the lost yes is still listed, as a yes without a result", left.size() == 1 && "YES".equals(left.getFirst().said()), left); check("4 (limit) it can't be given again", again.startsWith("409") && w.refunded() == 0, again); }
          else check("4 the card is still open, and the next yes pays", left.size() == 1 && left.getFirst().said() == null && again.contains(PAID) && w.refunded() == 64, left + again); }
        { World w = new World(); w.jdbc.sql("alter table cards add constraint secret check (asks is null)").update(); var model = Scripted.of(refund(64)); Outcome o = w.write(form, ORDER, "x", World.metered(model));
          check("4 the card can't be written: the caller is told, and nobody reads the error's text", o.stopped() != null && o.draft() == null && o.result() == null && w.refunded() == 0 && !(o + "" + model.seen).toLowerCase().contains("secret"), o + "" + model.seen); }
        { World w = new World(); String card = write(w, 64).card(); Outcome o = w.click(no(card), World.metered(new Scripted(i -> { throw new dev.langchain4j.exception.AuthenticationException("secret words"); })));
          check("4 the model fails after a no: the no counts, and what came of it is still right", w.refunded() == 0 && w.screen().isEmpty() && ("" + o.result()).endsWith("Two seats would be £64.") && (o.stopped() != null) == ours && !o.toString().contains("secret"), o); }
        for (String damage : new String[] {"update letters set memory = 'x'", "update letters set memory = null", "update letters set memory = replace(memory, '64', '192')", "update letters set memory = replace(memory, 'Desk$Tools', 'Desk$Till')", "update cards set request = 'x'", "update cards set request = replace(request, 'Desk$Tools', 'Desk$Till')"}) {
          World w = new World(); String card = write(w, 64).card(); w.jdbc.sql(damage).update(); Outcome o = click(w, yes(card, 1));
          check("4 a damaged row, or a tool that was renamed: £64 or nothing, and the answer is true (" + damage.replaceAll("update (\\w+) set (\\w+).*", "$1.$2") + ")", o.result() == null ? w.refunded() == 0 && o.stopped() != null : o.result().equals(PAID) && w.refunded() == 64, o); }

        { World w = new World(); String card = write(w, 192).card(); var model = Scripted.of(refund(32)); Outcome o = w.click(no(card), World.metered(model));
          check("5 a no pays nothing, and its reason gets there", w.refunded() == 0 && ("" + o.result()).endsWith("Two seats would be £64.") && (!ours || model.seen.toString().contains("Two seats would be £64.")), o + "" + model.seen);
          check("5 a new proposal after a no is a new card" + (ours ? "" : " (by hand the model isn't asked again)"), ours == (o.card() != null), o); check("5 the old card can't be answered again", said(() -> click(w, yes(card, 1))).startsWith("409") && w.refunded() == 0, w.refunded());
          if (ours) check("5 a yes to the new one pays the new one", click(w, yes(o.card(), 1)).result().startsWith("£32") && w.refunded() == 32, w.refunded()); }

        { String url = World.file(Files.createTempDirectory("h2")); String card; try (World w = new World(url)) { card = write(w, 64).card(); }
          try (World later = new World(url)) { boolean there = later.screen().getFirst().card().equals(card); Outcome o = click(later, yes(card, 1)); check("6 after a restart the card is there, and a yes pays it", there && later.refunded() == 64 && ("" + o.result()).equals(PAID), o); }
          try (World third = new World(url)) { check("6 and after another one the money is still refunded", third.refunded() == 64 && third.version() == 2, third.refunded()); } }
        { World w = new World(); w.office.counter(ORDER, 32); String card = write(w, 64).card(); int read = w.version(); w.office.reset(); w.office.counter(ORDER, 100); Outcome o = click(w, yes(card, read));
          check("2 a yes from before a reset doesn't count", w.refunded() == 100 && ("" + o.result()).startsWith(CHANGED), o); }
    }

    /** With the order's row held by somebody else for longer than the database waits. */
    static String locked(World w, Callable<?> c) throws Exception { try (Connection held = w.data.getConnection()) { held.setAutoCommit(false); held.createStatement().execute(HOLD_ORDER); String s = said(c); held.rollback(); return s; } }

    static void common() throws Exception {
        for (Object[] bad : new Object[][] {{true, "yes, but only £32"}, {false, null}, {false, " "}}) check("5 a yes with a reason, or a no without one, isn't taken: " + Arrays.toString(bad), said(() -> new Decision("card", (Boolean) bad[0], 1, (String) bad[1])).contains("a no needs a reason"), "");
        { World w = new World(); check("3 a card that nobody made", said(() -> w.click(yes("card-x", 1), World.metered(Scripted.of()))).startsWith("409"), ""); }
        // The till alone, as two processes would use it that both hold LangChain4j's question.
        { World w = new World(); form = "ours"; String card = write(w, 64).card(); form = "all"; var came = collide(w, HOLD_ORDER, () -> w.office.refund(ORDER, 64, card, 1), () -> w.office.refund(ORDER, 64, card, 1));
          check("3 one yes used twice at once at the till: paid once", w.refunded() == 64 && came.stream().filter(PAID::equals).count() == 1, came); }
        { World w = new World(); said(() -> w.office.refund(ORDER, 64, "card-x", 1)); check("4 the till doesn't pay for a card that isn't there", w.refunded() == 0, w.refunded()); }
        { World w = new World(); BoxOffice broken = new BoxOffice(w.jdbc, w.tx, new Cards(w.jdbc) { @Override void result(String id, String r) { throw new IllegalStateException("x"); } }); said(() -> broken.refund(ORDER, 64, "card", 1));
          check("4 the money and what the card says of it: both or neither", w.refunded() == 0, w.refunded()); }
        { World w = new World(); form = "ours"; write(w, 64); form = "all"; w.office = new BoxOffice(w.jdbc, w.tx, w.cards) { int reads; @Override public Order order(String id) { Order o = super.order(id); if (reads++ == 0) counter(id, 64); return o; } };
          var s = w.screen().getFirst(); check("2 the counter pays while the screen is read: the version belongs to the order beside it", s.version() == s.order().version(), s); }
    }
}
