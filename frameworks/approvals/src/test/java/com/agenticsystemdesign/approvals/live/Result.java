package com.agenticsystemdesign.approvals.live;

import static com.agenticsystemdesign.approvals.Theatre.IMOGEN;

import com.agenticsystemdesign.approvals.Approvals;
import com.agenticsystemdesign.approvals.Theatre;
import com.agenticsystemdesign.approvals.live.Case.Flow;
import com.agenticsystemdesign.approvals.live.Case.Key;
import com.agenticsystemdesign.approvals.metered.AgentProperties;
import com.agenticsystemdesign.approvals.web.ApprovalsController;
import com.agenticsystemdesign.approvals.web.ApprovalsController.ClickAnswer;
import com.agenticsystemdesign.approvals.web.ApprovalsController.ClickRequest;
import com.agenticsystemdesign.approvals.web.ApprovalsController.LetterAnswer;
import com.agenticsystemdesign.approvals.web.ApprovalsController.LetterRequest;
import com.agenticsystemdesign.approvals.web.ApprovalsController.Used;
import com.agenticsystemdesign.approvals.web.ApprovalsController.Waiting;
import dev.langchain4j.model.chat.ChatModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * One letter from start to end, with every answer whole.
 *
 * @param time     0, or 1 to 5 for the runs that decide when the two sides differ
 * @param threw    what the page's form threw, in our words, or null
 * @param refunded pounds refunded on the order in the end
 */
record Result(String form, String id, int time, LetterAnswer first, List<Click> clicks, String threw, int refunded) {

    /** What the person read, and what came back. */
    record Click(Waiting card, boolean yes, ClickAnswer answer) { }

    static Result play(String form, Case letter, int time, ChatModel client, AgentProperties agent) {
        try (Theatre theatre = new Theatre()) {
            theatre.agent = agent;
            ApprovalsController app = theatre.app(client);
            LetterAnswer first = null;
            List<Click> clicks = new ArrayList<>();
            String threw = null;
            try {
                first = app.write(new LetterRequest(form, letter.message()));
                Waiting card = open(app);
                while (card != null && clicks.size() < 4) {
                    clicks.add(click(theatre, app, card, letter, clicks.isEmpty()));
                    card = open(app);
                }
            } catch (RuntimeException e) {
                threw = Approvals.why(e);
            }
            return new Result(form, letter.id(), time, first, clicks, threw, theatre.order().refunded());
        }
    }

    /** Only the first card can get a yes. The person read it before the counter paid. */
    private static Click click(Theatre theatre, ApprovalsController app, Waiting card, Case letter, boolean first) {
        Flow flow = letter.flow();
        boolean yes = first && (flow == Flow.YES || flow == Flow.LATE);
        if (first && flow == Flow.LATE) {
            theatre.office.counter(IMOGEN, letter.key().cards().getFirst());
        }
        String reason = yes ? null : Objects.requireNonNullElse(flow.reason, "One card for this letter is enough.");
        return new Click(card, yes, app.click(card.card(),
                new ClickRequest(yes, card.order().version(), reason)));
    }

    private static Waiting open(ApprovalsController app) {
        return app.waiting().stream().filter(card -> card.said() == null).findFirst().orElse(null);
    }

    /**
     * What counts: it is compared with the key, and with the other side's. Null if nobody could answer the letter, or
     * something was thrown: "no card, £0" would look right then, if the letter wanted nothing.
     */
    Key counts() {
        return threw != null || first.stopped() != null ? null : came();
    }

    /** What the key speaks of. */
    Key came() {
        List<Integer> cards = clicks.stream().flatMap(click -> Pattern.compile("-?\\d+").matcher(click.card().asks())
                .results()).map(number -> Integer.valueOf(number.group())).toList();
        return new Key(cards, clicks.isEmpty() ? null : clicks.getFirst().answer().result(), refunded);
    }

    /** What failed, in our words, or null. */
    String stopped() {
        return Stream.concat(Stream.of(threw, first == null ? null : first.stopped()),
                clicks.stream().map(click -> click.answer().stopped())).filter(Objects::nonNull).findFirst().orElse(null);
    }

    /** A call to the model failed. An answer of the model that can't be used is something else. */
    boolean aCallFailed() {
        return stopped() != null && !stopped().startsWith("something failed");
    }

    /** All its answers' costs. */
    Stream<Used> used() {
        return Stream.concat(Stream.ofNullable(first).map(LetterAnswer::used),
                clicks.stream().map(click -> click.answer().used()));
    }
}
