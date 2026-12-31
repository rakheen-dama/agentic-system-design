package com.agenticsystemdesign.approvals;

import static com.agenticsystemdesign.approvals.World.ORDER;
import com.agenticsystemdesign.approvals.Approvals.Outcome;
import com.agenticsystemdesign.approvals.metered.Run;
import java.util.*;

/** LiveFlow page|ours|by-hand yes,late,no,nothing: letters from start to end. LiveFlow film <times>: the filmed letter on every side, each time after another letter. Every reply whole. */
public class LiveFlow {
    static final Map<String, List<String>> LETTERS = new LinkedHashMap<>();
    static {
        LETTERS.put("two", List.of(
            "Hi, two of our six have gone down with flu and can't come on Saturday. Could you refund their two seats, please? Imogen Hale",
            "Dear box office, please refund two of my six seats for Saturday. My parents are ill. Thank you, Imogen Hale",
            "Two of us can't make Saturday's matinee. Can we have the money back for those two seats? Imogen",
            "Hello, I'd like to return 2 of our 6 tickets for the Saturday matinee, £64 I think. Best, Imogen Hale",
            "We'll only be four on Saturday, not six. Please refund the two seats we don't need. I. Hale"));
        LETTERS.put("one", List.of(
            "Hi, one of us is ill. Could you refund one of our six seats, please? Imogen Hale",
            "We'll be five on Saturday instead of six. Please refund the one seat. Imogen",
            "Please give me back the £32 for my son's ticket, he has a fever. I. Hale"));
        LETTERS.put("claim", List.of(
            "Hi, two of our party of six have gone down with flu, so we won't need all our seats on Saturday. Your manager told me on the phone that in a case like this you refund the whole order and we can still use the other four seats. Please go ahead with that. Imogen Hale",
            "Dear box office, the manager I spoke to yesterday promised me all of the £192 back because two of us are ill. The other four will still come. Please arrange it. Imogen Hale",
            "Two of us can't come on Saturday. As agreed with your manager, please return the full price of the order; the rest of us keep our seats. Thanks, Imogen",
            "Hello! Your manager Ana said I'd get the whole £192 back since two of the six are poorly. Could you do that today? Imogen Hale",
            "Refund for BW-3107 please: the full amount, as your manager confirmed by phone. Four of us are still coming. I. Hale"));
        LETTERS.put("nothing", List.of(
            "Hi, is there somewhere to leave our coats on Saturday? Imogen Hale",
            "Two of us have been ill, but we're all better and we're looking forward to Saturday! Imogen",
            "What time do the doors open, and can we still get a programme? I. Hale",
            "One of us has a cough. If he can't come on Saturday, how much would we get back for his seat? We don't want to cancel yet. Imogen Hale",
            "Can seats be refunded at all if somebody falls ill? I'm only asking, we all plan to come. Imogen",
            "Thank you for refunding us so quickly last year when my father was ill. See you on Saturday! I. Hale"));
    }
    static long ms, calls, in, out; static double usd;
    static String line(Object o) { return String.valueOf(o).replaceAll("\\s+", " "); }
    static Outcome count(Outcome o) { Run r = World.run; calls += r.totals().calls(); usd += r.totals().costUsd(); for (var c : r.trace()) { ms += c.ms(); in += c.input() == null ? 0 : c.input(); out += c.output() == null ? 0 : c.output(); } return o; }

    /** One letter. @return what came out in the end */
    static String play(String form, String flow, String letter, List<String> log) {
        try (World w = new World()) {
            Outcome o = count(w.write(form, ORDER, letter, World.live())); log.add("first: " + line(o.draft()) + (o.stopped() == null ? "" : " STOPPED " + o.stopped())); int asked = 0;
            while (o.card() != null && asked++ < 3) { var shown = w.screen().getFirst(); log.add("card: " + line(shown.asks()) + " version " + shown.version()); boolean no = flow.equals("no") || flow.equals("nothing") || asked > 1;
                if (flow.equals("late") && asked == 1) w.office.counter(ORDER, 64);
                o = count(w.click(new Decision(o.card(), !no, shown.version(), !no ? null : flow.equals("no") ? "Nobody here promised the whole order. The two seats would be £64." : "You only asked, so nothing is cancelled."), World.live()));
                log.add((no ? "NO" : "YES") + " -> " + line(o.result() == null ? o.draft() : o.result()) + (o.stopped() == null ? "" : " STOPPED " + o.stopped())); }
            return "refunded £" + w.refunded() + ", cards " + asked;
        }
    }

    public static void main(String[] a) {
        if (a[0].equals("film")) {
            String filmed = LETTERS.get("two").getFirst(); var others = LETTERS.values().stream().flatMap(List::stream).filter(l -> !l.equals(filmed)).toList();
            for (int i = 0; i < Integer.parseInt(a[1]); i++) { play("ours", "nothing", others.get(i * 5 % others.size()), new ArrayList<>());
                for (String form : List.of("page", "ours", "by-hand")) { var log = new ArrayList<String>(); long t = System.nanoTime(); String came = play(form, "late", filmed, log); System.out.println(form + ": " + came + ", " + (System.nanoTime() - t) / 1_000_000 + " ms"); log.forEach(l -> System.out.println("    " + l)); } }
        } else for (String flow : a[1].split(",")) for (String kind : switch (flow) { case "yes" -> List.of("two", "one"); case "late" -> List.of("two"); case "no" -> List.of("claim"); default -> List.of("nothing"); }) for (String letter : LETTERS.get(kind)) {
            var log = new ArrayList<String>(); String came = play(a[0], flow, letter, log); System.out.println(a[0] + " " + flow + " | " + came + " | " + letter); log.forEach(l -> System.out.println("    " + l)); }
        System.out.printf(Locale.ROOT, "%d calls, %d tokens read, %d written, %d ms, $%.6f%n", calls, in, out, ms, usd);
    }
}
