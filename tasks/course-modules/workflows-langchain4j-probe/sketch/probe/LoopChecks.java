package com.agenticsystemdesign.workflows.loop;
import com.agenticsystemdesign.workflows.*;
import java.util.*;
class LoopChecks {
    static final Notice N = new Notice("r", "F", List.of("17:40"), List.of("bank"));
    static String review(String over, String quote) { return "{\"overpromised\":{\"quote\":\"" + quote + "\",\"why\":\"w\",\"verdict\":\"" + over + "\"},\"contradicted\":{\"quote\":\"\",\"why\":\"\",\"verdict\":\"OK\"}}"; }
    static final String OK = review("OK", "");
    static NoticeGraph.Ending go(Stub s, String first, Stub.Reply... replies) { s.got.clear(); s.answer = Stub.inTurn(replies); return NoticeGraph.run(P.model(P.run(), s.url()), N, first); }
    public static void main(String[] a) throws Exception { try (Stub s = new Stub(null)) {
        var e = go(s, "At 17:40.", Stub.says(OK)); P.check("C7 a right notice comes back unchanged after one call", e.why().equals("PASSED") && e.text().equals("At 17:40.") && s.got.size() == 1, e);
        e = go(s, "no time", Stub.says("At 17:40."), Stub.says(OK)); P.check("C7 code finds a missing detail, the reviser adds it, the critic reads it", e.why().equals("PASSED") && e.drafts() == 2 && s.got.size() == 2, e);
        e = go(s, "It was the bank.", Stub.says("still nothing"), Stub.says("The bank did it."), Stub.says("nothing again")); P.check("C7 never passes: the best draft, and why it ended", e.why().equals("ROUNDS USED UP") && e.drafts() == 4 && e.text().equals("still nothing") && s.got.size() == 3, e + "" + s.got.size());
        e = go(s, "At 17:40.", Stub.fails(400)); P.check("H the critic's call fails: the draft is there, and nobody has reviewed it", e.why().startsWith("STOPPED") && e.text().equals("At 17:40.") && !e.open().isEmpty(), e); System.out.println("      " + e);
        e = go(s, "no time", Stub.says("At 17:40. The bank."), Stub.fails(400)); P.check("H the reviser's second call fails: the best draft so far", e.why().startsWith("STOPPED") && e.drafts() == 2, e);
        e = go(s, "no time", Stub.says("")); P.check("H the reviser says nothing", e.why().startsWith("STOPPED") && e.text().equals("no time"), e);
        e = go(s, "At 17:40.", Stub.says(review("VIOLATED", "not in it")), Stub.says(OK)); P.check("H an accusation without a quote is asked for again", e.why().equals("PASSED") && s.got.size() == 2, e);
        String both = "{\"overpromised\":{\"quote\":\"not in it\",\"why\":\"w\",\"verdict\":\"VIOLATED\"},\"contradicted\":{\"quote\":\"At 17:40\",\"why\":\"w\",\"verdict\":\"VIOLATED\"}}";
        e = go(s, "At 17:40.", Stub.says(both), Stub.says("At 17:40!"), Stub.says(review("VIOLATED", "not in it")), Stub.says(review("VIOLATED", "not in it"))); P.check("H one accusation with a quote counts; one without never passes a draft", e.why().startsWith("STOPPED") && e.drafts() == 2 && !e.open().isEmpty() && s.got.size() == 4, e + "" + s.got.size());
        e = go(s, "At 17:40.", Stub.says(review("VIOLATED", "At 17:40")), Stub.says("no time"), Stub.says("At 17:40!"), Stub.says(OK)); P.check("H a skipped critic leaves no old review", e.why().equals("PASSED") && e.drafts() == 3, e + "" + s.got.size());
        e = go(s, "At 17:40.", Stub.says("")); P.check("H the critic says nothing, twice", e.why().startsWith("STOPPED") && s.got.size() == 2, e);
    } }
}
