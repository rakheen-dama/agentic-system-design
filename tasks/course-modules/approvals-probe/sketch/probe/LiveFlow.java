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
        void write(String letter) { if (ours) { var o = w.desk.answer("BW-3107", letter, World.live()); reply = o.reply(); card = o.card(); } else { var o = w.byHand.answer("BW-3107", letter, World.live()); reply = o.reply(); card = o.request(); } add(); said.add("reply: " + LiveMark.line(reply)); }
        void decide(boolean yes, int read, String why) { if (ours) { var o = w.desk.decide(card, new Decision(yes, read, why), World.live()); reply = o.reply(); card = o.card(); } else { var o = w.byHand.decide(card, new Decision(yes, read, why), World.live()); reply = o.reply(); card = o.request(); } add(); said.add((yes ? "YES" : "NO") + " -> reply: " + LiveMark.line(reply)); }
        String asks() { return ours ? w.desk.cards().toString() : w.byHand.cards().toString(); }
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
                        case "changed" -> { int read = s.version(); s.w.counter(64); try { s.decide(true, read, ""); } catch (Desk.Conflict e) { s.said.add("409 " + e.getMessage()); s.decide(false, s.version(), "The two seats were refunded at the counter this morning."); } }
                        case "race" -> { Desk raced = s.w.desk; int read = s.version();
                            var office = new BoxOffice(s.w.jdbc, s.w.tx) { boolean once; @Override public String refund(String o, int p, Decision r) { if (!once) { once = true; s.w.counter(64); } return super.refund(o, p, r); } };
                            if (ours) { var o = new Desk(office, s.w.letters, s.w.jdbc).decide(s.card, new Decision(true, read, ""), World.live()); s.said.add("YES, too late -> reply: " + LiveMark.line(o.reply()) + (o.card() == null ? "" : " CARD " + s.asks())); }
                            else { var o = new ByHand(office, s.w.letters, s.w.jdbc, s.w.tx).decide(s.card, new Decision(true, read, ""), World.live()); s.said.add("YES, too late -> reply: " + LiveMark.line(o.reply()) + (o.request() == null ? "" : " CARD " + s.asks())); } add(); }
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
