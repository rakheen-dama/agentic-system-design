package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.Letters.Letter;
import java.util.*;

/** LiveFilm0 times: the filmed letter at temperature 0 on every side, each time after another letter. */
public class LiveFilm0 {
    public static void main(String[] a) {
        String two = LiveMark.LETTERS.get("two").getFirst(); var others = LiveMark.LETTERS.values().stream().flatMap(List::stream).filter(l -> !l.equals(two)).toList();
        for (int i = 0; i < Integer.parseInt(a[0]); i++) {
            World before = new World(); before.desk.answer("BW-3107", others.get((i * 5) % others.size()), World.live());
            World w = new World(); Documented page = new Documented(w.letters, w.jdbc, false, 0.0); Letter l = w.letters.add("BW-3107", two); long t = System.nanoTime();
            var asked = page.answer(l, w.office.order("BW-3107"), World.live()).toolApprovalRequest(); w.counter(64);
            String reply = asked == null ? "NO CARD" : LiveMark.line(page.yes(l, asked, World.live()).content());
            System.out.printf("page: refunded £%d, %d ms | %s%n", w.refunded(), (System.nanoTime() - t) / 1_000_000, reply);
            for (boolean ours : new boolean[] {true, false}) { World v = new World(); t = System.nanoTime(); String card = ours ? v.desk.answer("BW-3107", two, World.live()).card() : v.byHand.answer("BW-3107", two, World.live()).request(); v.counter(64); String c = "accepted";
                if (card == null) { System.out.println((ours ? "ours" : "hand") + ": NO CARD"); continue; }
                Decision yes = new Decision(true, 1, ""), no = new Decision(false, 2, "The two seats were refunded at the counter this morning.");
                try { if (ours) v.desk.decide(card, yes, World.live()); else v.byHand.decide(card, yes, World.live()); } catch (Desk.Conflict e) { c = "409"; }
                String r = ours ? v.desk.decide(card, no, World.live()).reply() : v.byHand.decide(card, no, World.live()).reply();
                System.out.printf("%s: yes %s, no -> refunded £%d, %d ms | %s%n", ours ? "ours" : "hand", c, v.refunded(), (System.nanoTime() - t) / 1_000_000, LiveMark.line(r)); }
        }
    }
}
