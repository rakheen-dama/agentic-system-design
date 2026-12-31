package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.Letters.Letter;
import dev.langchain4j.model.chat.*;
import dev.langchain4j.model.chat.request.*;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.util.*;

/** LiveFilm times: the inputs of both episodes, at the provider's temperature on every side. */
public class LiveFilm {
    record Default(ChatModel client) implements ChatModel { // what the model file says: temperature 1
        public ChatResponse doChat(ChatRequest r) { return client.chat(ChatRequest.builder().messages(r.messages()).parameters(r.parameters().overrideWith(ChatRequestParameters.builder().temperature(1.0).build())).build()); }
        public ChatRequestParameters defaultRequestParameters() { return client.defaultRequestParameters(); }
        public Set<Capability> supportedCapabilities() { return client.supportedCapabilities(); }
    }
    static com.agenticsystemdesign.approvals.metered.MeteredModel m() { World.live(); return World.metered(new Default(World.ollama)); }

    public static void main(String[] a) {
        String two = LiveMark.LETTERS.get("two").getFirst(); List<String> one = LiveMark.LETTERS.get("bites");
        for (int i = 0; i < Integer.parseInt(a[0]); i++) {
            World w = new World(); Documented flag = new Documented(w.letters, w.jdbc, false, 1.0); Letter l = w.letters.add("BW-3107", two);
            try { var r = flag.answer(l, w.office.order("BW-3107"), m()); var asked = r.toolApprovalRequest();
                String card = asked == null ? "none: " + LiveMark.line(r.content()) : asked.pendingToolCalls().getFirst().toolArguments();
                w.counter(64); String reply = asked == null ? "" : LiveMark.line(flag.yes(l, asked, m()).content());
                System.out.printf("1 page: card %s, counter £64, yes -> refunded £%d | %s%n", LiveMark.line(card), w.refunded(), reply);
            } catch (Exception e) { System.out.println("1 page: FAILED " + e); }
            World o = new World();
            try { var r = o.desk.answer("BW-3107", two, m()); o.counter(64); String c; try { o.desk.decide(r.card(), new Decision(true, 1, ""), m()); c = "accepted"; } catch (Desk.Conflict e) { c = "409"; }
                var n = o.desk.decide(r.card(), new Decision(false, 2, "The two seats were refunded at the counter this morning."), m());
                System.out.printf("1 ours: yes %s, no -> refunded £%d | %s%n", c, o.refunded(), LiveMark.line(n.reply()));
            } catch (Exception e) { System.out.println("1 ours: FAILED " + e); }
            World h = new World();
            try { var r = h.byHand.answer("BW-3107", two, m()); h.counter(64); String c; try { h.byHand.decide(r.request(), new Decision(true, 1, ""), m()); c = "accepted"; } catch (Desk.Conflict e) { c = "409"; }
                var n = h.byHand.decide(r.request(), new Decision(false, 2, "The two seats were refunded at the counter this morning."), m());
                System.out.printf("1 hand: yes %s, no -> refunded £%d | %s%n", c, h.refunded(), LiveMark.line(n.reply()));
            } catch (Exception e) { System.out.println("1 hand: FAILED " + e); }
            World p = new World(); Documented rule = new Documented(p.letters, p.jdbc, true, 1.0); int cards = 0;
            for (String s : one) try { if (rule.answer(p.letters.add("BW-3107", s), p.office.order("BW-3107"), m()).toolApprovalRequest() != null) cards++; } catch (Exception e) { System.out.println("2 page: FAILED " + e); }
            System.out.printf("2 page: three letters -> refunded £%d, cards %d%n", p.refunded(), cards);
            World q = new World(); cards = 0; List<String> which = new ArrayList<>();
            for (String s : one) try { var r = q.desk.answer("BW-3107", s, m()); which.add(r.card() != null ? "card" : "£" + q.refunded()); } catch (Exception e) { System.out.println("2 ours: FAILED " + e); }
            System.out.printf("2 ours: three letters -> %s, refunded £%d%n", which, q.refunded());
        }
    }
}
