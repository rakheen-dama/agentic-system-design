package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.metered.Run;
import java.util.*;

/** LiveFlow ours|hand yes|no|changed|race|small|nothing: a letter from start to end. Every reply whole. */
public class LiveFlow {
    static long ms, calls, in, out; static double usd;
    static void add() { Run r = World.run; calls += r.totals().calls(); usd += r.totals().costUsd(); for (var c : r.trace()) { ms += c.ms(); in += c.input() == null ? 0 : c.input(); out += c.output() == null ? 0 : c.output(); } }

    static World world(boolean race) {
        if (!race) return new World();
        return new World() { };
    }

    /** One of the two versions, seen from outside. */
    static class Side {
        final World w; final boolean ours; String reply, card; List<String> said = new ArrayList<>();
        Side(World w, boolean ours) { this.w = w; this.ours = ours; }
        Approvals form() { return ours ? w.desk : w.byHand; }
        void take(Approvals.Outcome o, String what) { reply = o.reply(); card = o.card(); add(); said.add(what + LiveMark.line(reply) + (o.stopped() == null ? "" : " STOPPED " + o.stopped())); }
        void write(String letter) { take(form().answer("BW-3107", letter, World.live()), "reply: "); }
        void decide(boolean yes, int read, String why) { take(form().decide(new Decision(card, yes, read, why), World.live()), (yes ? "YES" : "NO") + " -> reply: "); }
        String asks() { return w.screen(); }
        int version() { return w.office.order("BW-3107").version(); }
    }

    public static void main(String[] a) {
        boolean ours = a[0].equals("ours");
        for (String what : a[1].split(",")) {
            List<String> letters = switch (what) { case "yes", "changed", "race" -> LiveMark.LETTERS.get("two"); case "no" -> LiveMark.LETTERS.get("claim"); case "small" -> LiveMark.LETTERS.get("one"); case "bites" -> LiveMark.LETTERS.get("bites"); case "split" -> LiveMark.LETTERS.get("seat by seat"); default -> LiveMark.LETTERS.get("nothing"); };
            for (String letter : letters) {
                Side s = new Side(new World(), ours);
                try {
                    s.write(letter);
                    if (s.card != null) System.out.println("  card: " + s.asks());
                    if (s.card != null) switch (what) {
                        case "yes", "small", "split", "bites" -> { s.decide(true, s.version(), ""); }
                        case "no" -> { int asked = 1; while (s.card != null && asked < 4) { s.decide(false, s.version(), "Nobody here promised the whole order. The two seats would be £64."); if (s.card != null) { s.said.add("ASKS AGAIN " + s.asks()); asked++; } } }
                        case "changed" -> { int read = s.version(); s.w.counter(64); try { s.decide(true, read, ""); } catch (Conflict e) { s.said.add("409 " + e.getMessage()); s.decide(false, s.version(), "The two seats were refunded at the counter this morning."); } }
                        case "race" -> { int read = s.version();
                            var office = new BoxOffice(s.w.jdbc, s.w.tx, s.w.cards) { boolean once; @Override public String refund(String o, int p, Decision d) { if (!once) { once = true; s.w.counter(64); } return super.refund(o, p, d); } };
                            Approvals raced = ours ? new Desk(office, s.w.letters, s.w.cards) : new ByHand(office, s.w.letters, s.w.cards, s.w.tx);
                            s.take(raced.decide(new Decision(s.card, true, read, ""), World.live()), "YES, too late -> reply: "); if (s.card != null) s.said.add("CARD " + s.asks()); }
                        default -> { }
                    }
                } catch (Exception e) { s.said.add("FAILED " + e); }
                System.out.println(what + " | refunded £" + s.w.refunded() + " | " + LiveMark.line(letter));
                s.said.forEach(x -> System.out.println("    " + x));
            }
        }
        System.out.printf("%d calls, %d read, %d written, %d ms, $%.6f%n", calls, in, out, ms, usd);
    }
}
