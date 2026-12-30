package com.agenticsystemdesign.workflows.chain;
import com.agenticsystemdesign.workflows.*;
import com.agenticsystemdesign.workflows.metered.Run;
import java.util.*;
class ChainChecks {
    static final Exhibit COMPASS = new Exhibit("Pocket compass", "Brass", List.of("\"Thomas Varrick\" on the dial", "receipt, 1866", "Edith's from 1859"), List.of(new Exhibit.Maker("Thomas Varrick", 1815, 1859), new Exhibit.Maker("Edith Varrick", 1859, 1884)));
    static String facts(String maker, int year) { return "{\"maker\":\"" + maker + "\",\"madeYear\":" + year + "}"; }
    static final String THOMAS = facts("Thomas Varrick", 1866), EDITH = facts("Edith Varrick", 1866);
    static String go(Stub s, Stub.Reply... replies) { s.got.clear(); s.answer = Stub.inTurn(replies); Run run = P.run();
        try { return "DONE " + P.line(ChainGraph.build(P.model(run, s.url())).invoke(Map.of("exhibit", COMPASS, "entry", COMPASS.entry()))); } catch (RuntimeException e) { return "STOPPED " + Failures.why(e).orElse("BUG " + e); } }
    public static void main(String[] a) throws Exception { try (Stub s = new Stub(null)) {
        String r = go(s, Stub.says(THOMAS), Stub.says(EDITH), Stub.says("a label"), Stub.says("a guide"));
        P.check("C1 a misread is sent back once, with the reason, before any text", r.contains("Edith") && s.got.size() == 4 && s.got.get(1).contains("worked from 1815 to 1859") && s.got.get(2).contains("Made by: Edith Varrick") && !s.got.get(2).contains("receipt"), r + s.got.size());
        r = go(s, Stub.says(THOMAS), Stub.says(THOMAS), Stub.says(EDITH), Stub.says("x"));
        P.check("C1 wrong twice: stopped after exactly 2 calls", r.startsWith("STOPPED maker: Thomas") && s.got.size() == 2, r + s.got.size());
        r = go(s, Stub.says(facts("NOT_LISTED", 1866)), Stub.says(EDITH), Stub.says("x"));
        P.check("C2 'nobody' ends the chain and isn't sent back", r.startsWith("STOPPED nobody") && s.got.size() == 1, r + s.got.size());
        for (String first : List.of("", "null", "[]", "prose " + EDITH, EDITH + " or " + THOMAS, "{\"maker\":null,\"madeYear\":1866}", "{\"maker\":\"Edith Varrick\"}", facts("Edith Varrick", 1859).replace("1859", "1700"))) {
            r = go(s, Stub.says(first), Stub.says(EDITH), Stub.says("a label"), Stub.says("a guide")); P.check("H gate: first reply " + (first.isEmpty() ? "empty" : first), r.startsWith("DONE") && s.got.size() == 4, r + s.got.size()); }
        r = go(s, Stub.says(EDITH), Stub.says("a label that is cut", "length", 0), Stub.says("x")); P.check("H half a text is no text", r.contains("cut off") && s.got.size() == 2, r + s.got.size());
    } }
}
