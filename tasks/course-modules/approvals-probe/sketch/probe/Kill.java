package com.agenticsystemdesign.approvals;

import static com.agenticsystemdesign.approvals.Checks.*;
import static com.agenticsystemdesign.approvals.World.ORDER;
import dev.langchain4j.data.message.AiMessage;
import java.nio.file.*;
import java.util.*;

/** The process is killed at a named point, on the module's URL and pool. What is left, and what does the yes do when it is given again? */
public class Kill {
    static void die() { Runtime.getRuntime().halt(9); }
    /** The same box office, with a stop in it. */
    static void stop(World w, String at) {
        w.office = new BoxOffice(w.jdbc, w.tx, w.cards) { @Override public String refund(String o, int p, String c, int r) {
            if (at.equals("before the money")) die(); String s = super.refund(o, p, c, r); if (at.equals("after the money") && !org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) die(); return s; } };
    }
    public static void main(String[] a) throws Exception {
        if (a.length == 2) { try { System.out.println("opened: " + new World(a[1]).version()); } catch (RuntimeException e) { Throwable t = e; while (t.getCause() != null) t = t.getCause(); System.out.println("refused: " + t.getMessage()); } return; }
        if (a.length > 3) { try (World w = new World(a[1])) { String card = w.cards.waiting().getFirst().id(); w.version(); while (System.currentTimeMillis() < Long.parseLong(a[3])) Thread.onSpinWait(); System.out.println(said(() -> w.click(yes(card, 1), World.metered(Scripted.of())))); } return; }
        if (a.length > 1) { try (World w = new World(a[1])) { form = a[0]; stop(w, a[2]); boolean no = a[2].startsWith("in a no"); String card = w.screen().getFirst().card();
            w.click(no ? no(card) : yes(card, 1), World.metered(new Scripted(i -> { if (a[2].contains("letter")) die(); return AiMessage.from("Dear Imogen."); }))); if (form.equals("by-hand")) die(); } return; }
        for (String[] c : new String[][] {{"ours", "before the money"}, {"ours", "after the money"}, {"ours", "in a no, while the letter is written"}, {"by-hand", "before the money"}, {"by-hand", "after the money"}}) {
            String url = World.file(Files.createTempDirectory("h2")); form = c[0]; List<dev.langchain4j.data.message.ChatMessage> before; String letter;
            try (World w = new World(url)) { write(w, 64); letter = w.cards.waiting().getFirst().letter(); before = w.talk.getMessages(letter); }
            int code = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "-cp", System.getProperty("java.class.path"), Kill.class.getName(), c[0], url, c[1]).inheritIO().start().waitFor();
            try (World later = new World(url)) { boolean ours = form.equals("ours"), before2 = c[1].startsWith("before"), money = c[1].startsWith("after");
                var card = later.jdbc.sql("select * from cards").query(Cards.Card.class).single(); String left = "£" + later.refunded() + ", said " + card.said() + ", result: " + card.result() + ", listed " + later.screen().size(), name = "killed " + c[1] + ": ";
                check(name + left, code == 9 && later.refunded() == (money ? 64 : 0) && (before2 ? card.result() == null && later.screen().size() == 1 && Objects.equals(ours ? "YES" : null, card.said()) : card.result() != null && later.screen().isEmpty()), "");
                String again = said(() -> click(later, yes(card.id(), later.version())));
                check(name + "the yes again: " + (again.startsWith("409") ? "409" : "it counts") + ", £" + later.refunded(), later.refunded() == (money || before2 && !ours ? 64 : 0) && again.startsWith("409") == (ours || !before2), again);
                if (ours && before2) { // what giving it again would take: the conversation as it was when it asked, and the click taken back
                    later.talk.updateMessages(letter, before); later.jdbc.sql("update cards set said = null").update();
                    System.out.println("      with both rows put back as they were: " + said(() -> click(later, yes(card.id(), 1)).result())); }
            }
        }
        { form = "all"; String url = World.file(Files.createTempDirectory("h2")); try (World w = new World(url)) { Process p = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "-cp", System.getProperty("java.class.path"), Kill.class.getName(), "open", url).redirectErrorStream(true).start(); String came = new String(p.getInputStream().readAllBytes()); p.waitFor();
            check("a second process can't open the module's file while the app runs: " + came.strip().replaceAll("[^ ]*/", ""), came.startsWith("refused: "), came); } }
        // The clicks from two processes need a URL that the module doesn't have: ;AUTO_SERVER=TRUE.
        for (String f : new String[] {"page", "ours", "by-hand"}) { form = f; List<Integer> paid = new ArrayList<>(); List<Long> counted = new ArrayList<>();
            for (int i = 0; i < 5; i++) { Path dir = Files.createTempDirectory("h2"); String url = World.file(dir) + ";AUTO_SERVER=TRUE"; try (World w = new World(url)) { write(w, 64); String at = "" + (System.currentTimeMillis() + 2500); List<Process> two = new ArrayList<>();
                for (int k = 0; k < 2; k++) two.add(new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "-cp", System.getProperty("java.class.path"), Kill.class.getName(), f, url, "two", at).redirectErrorStream(true).start());
                long n = 0; for (Process p : two) { if (new String(p.getInputStream().readAllBytes()).contains("Outcome[")) n++; p.waitFor(); } counted.add(n); paid.add(w.refunded()); } }
            boolean once = paid.stream().allMatch(p -> p == 64) && counted.stream().allMatch(n -> n == 1); if (f.equals("page")) System.out.println("      page: two processes click yes on one card, 5 times: paid " + paid + ", clicks that counted " + counted);
            else check("two processes click yes on one card, 5 times: paid " + paid + ", clicks that counted " + counted, once, ""); }
        System.out.println(red == 0 ? "all green, " + all + " checks" : red + " red"); System.exit(red == 0 ? 0 : 1);
    }
}
