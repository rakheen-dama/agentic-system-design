package com.agenticsystemdesign.approvals;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.service.tool.policy.*;
import dev.langchain4j.test.mock.MockChatModel;
import java.util.*;

/** Repro: a yes that is used for another call than the one that was read. No model. */
public class Repro {
    static ToolExecutionRequest call(String args) { return MockChatModel.toolCall("refund", args); }
    static AiMessage turn(String... args) { return AiMessage.from(Arrays.stream(args).map(Repro::call).toList()); }
    /** One answer of the model that opens the card, then what it does in the resumed run. */
    record Case(String name, AiMessage first, List<AiMessage> then) { }

    static final List<Case> CASES = List.of(
        new Case("64.5 fails, then \"192\"", turn("{\"amount\": 64.5}"), List.of(turn("{\"amount\": \"192\"}"))),
        new Case("64.5 fails, then \"64\"", turn("{\"amount\": 64.5}"), List.of(turn("{\"amount\": \"64\"}"))),
        new Case("64.5 fails, then 192", turn("{\"amount\": 64.5}"), List.of(turn("{\"amount\": 192}"))),
        new Case("64.5 fails, then 192.0", turn("{\"amount\": 64.5}"), List.of(turn("{\"amount\": 192.0}"))),
        new Case("64.5 fails, then \"192\" beside a card", turn("{\"amount\": 64.5}"), List.of(turn("{\"amount\": \"192\"}", "{\"amount\": 64}"))),
        new Case("64 is paid, then \"64\"", turn("{\"amount\": 64}"), List.of(turn("{\"amount\": \"64\"}"))),
        new Case("batch: 64 and 128 on one card", turn("{\"amount\": 64}", "{\"amount\": 128}"), List.of()),
        new Case("batch: 64 and 64 on one card", turn("{\"amount\": 64}", "{\"amount\": 64}"), List.of()),
        new Case("batch: 64.5 and 64 on one card", turn("{\"amount\": 64.5}", "{\"amount\": 64}"), List.of()),
        new Case("batch: 32 beside 64", turn("{\"amount\": 32}", "{\"amount\": 64}"), List.of()),
        new Case("batch: \"192\" beside 64", turn("{\"amount\": \"192\"}", "{\"amount\": 64}"), List.of()));

    static MockChatModel script(List<AiMessage> turns) { MockChatModel m = null; for (AiMessage t : turns) m = m == null ? MockChatModel.thatResponds(t) : m.thenResponds(t); return (m == null ? MockChatModel.thatResponds("Dear Imogen.") : m.thenResponds("Dear Imogen.")).thenRepeats(); }

    public static void main(String[] a) {
        for (Case c : CASES) for (String side : List.of("ours", "hand", "page flag", "page rule")) {
            World w = new World(); String before, card, came;
            try {
                if (!side.startsWith("page")) { Approvals form = side.equals("ours") ? w.desk : w.byHand; var o = form.answer("BW-3107", "x", World.metered(script(List.of(c.first)))); before = "£" + w.refunded(); card = o.card() == null ? "no card" : "£" + w.cards.open().getFirst().pounds();
                    came = o.card() == null ? "" : next(form.decide(new Decision(o.card(), true, w.office.order("BW-3107").version(), ""), World.metered(script(c.then))).card()); }
                else { Documented form = new Documented(w.letters, w.jdbc, side.equals("page rule"), 0.0); var l = w.letters.add("BW-3107", "x"); var r = form.answer(l, w.office.order("BW-3107"), World.metered(script(List.of(c.first)))); before = "£" + w.refunded();
                    ToolApprovalRequest q = r.toolApprovalRequest(); card = q == null ? "no card" : q.toolCalls().stream().map(ToolCallWithStatus::toolArguments).toList().toString();
                    came = q == null ? "" : next(form.yes(l, q, World.metered(script(c.then))).toolApprovalRequest()); }
            } catch (RuntimeException e) { before = "?"; card = "?"; came = e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()).lines().findFirst().orElse(""); }
            System.out.printf("%-40s %-10s before the yes %s, card %s -> refunded £%d %s%n", c.name, side, before, card, w.refunded(), came);
        }
    }
    static String next(Object card) { return card == null ? "" : "(asks again)"; }
}
