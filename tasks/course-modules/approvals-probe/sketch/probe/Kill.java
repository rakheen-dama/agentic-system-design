package com.agenticsystemdesign.approvals;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.test.mock.MockChatModel;
import java.nio.file.*;
import java.util.*;

/** Kill ours|hand: the process dies after the yes and before the money. What is left, and what does a second yes do? */
public class Kill {
    static MockChatModel says() { return MockChatModel.thatResponds("Dear Imogen.").thenRepeats(); }
    static String decide(World w, boolean ours, String card, BoxOffice office) {
        Decision yes = new Decision(true, 1, "");
        try { return ours ? new Desk(office, w.letters, w.jdbc).decide(card, yes, World.metered(says())).toString() : new ByHand(office, w.letters, w.jdbc, w.tx).decide(card, yes, World.metered(says())).toString(); }
        catch (Desk.Conflict e) { return "409 " + e.getMessage(); }
    }
    public static void main(String[] a) throws Exception {
        boolean ours = a[0].equals("ours");
        if (a.length > 1) { World w = new World(a[1]); decide(w, ours, a[2], new BoxOffice(w.jdbc, w.tx) { @Override public String refund(String o, int p, Decision d) { System.out.println("yes received"); try { Thread.sleep(60_000); } catch (InterruptedException e) { } return super.refund(o, p, d); } }); return; }
        String url = "jdbc:h2:file:" + Files.createTempDirectory("h2") + "/box"; World w = new World(url);
        var model = MockChatModel.thatCallsTool("refund", Map.of("amount", 64)).thenResponds("Dear Imogen.");
        String card = ours ? w.desk.answer("BW-3107", "Two seats", World.metered(model)).card() : w.byHand.answer("BW-3107", "Two seats", World.metered(model)).request();
        Thread.sleep(500);
        Process p = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "-cp", System.getProperty("java.class.path"), "com.agenticsystemdesign.approvals.Kill", a[0], url, card).redirectErrorStream(true).start();
        var out = p.inputReader(); String line; while ((line = out.readLine()) != null && !line.contains("yes received")) System.out.println("  child: " + line);
        p.destroyForcibly().waitFor(); Thread.sleep(1500);
        World later = new World(url);
        System.out.println(a[0] + ": killed after the yes. refunded £" + later.refunded() + ", cards " + (ours ? later.desk.cards().size() : later.byHand.cards().size()));
        System.out.println(a[0] + ": the yes again: " + decide(later, ours, card, later.office));
        System.out.println(a[0] + ": refunded £" + later.refunded() + ", cards " + (ours ? later.desk.cards().size() : later.byHand.cards().size()));
    }
}
