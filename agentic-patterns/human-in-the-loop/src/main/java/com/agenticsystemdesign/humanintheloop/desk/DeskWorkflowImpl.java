package com.agenticsystemdesign.humanintheloop.desk;

import com.agenticsystemdesign.humanintheloop.card.Card;
import com.agenticsystemdesign.humanintheloop.card.Decision;
import com.agenticsystemdesign.humanintheloop.card.Decision.Kind;
import com.agenticsystemdesign.humanintheloop.card.Decision.Outcome;
import com.agenticsystemdesign.humanintheloop.card.Proposal;
import com.agenticsystemdesign.humanintheloop.desk.DeskSteps.Assessment;
import com.agenticsystemdesign.humanintheloop.desk.DeskSteps.Execution;
import com.agenticsystemdesign.humanintheloop.policy.RiskPolicy;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The agent proposes, the policy says who must own it, a person decides for as long as that takes, and the executor runs
 * what was decided. Temporal keeps the run's place: a crash anywhere in here continues where it was, with the same card.
 */
public class DeskWorkflowImpl implements DeskWorkflow {

    public static final int MAX_TURNS = 6;
    private static final int MAX_ERRORS = 3;
    private static final int MAX_CARDS = 3;

    private final DeskSteps.Agent agent = Workflow.newActivityStub(DeskSteps.Agent.class, ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofMinutes(4)) // longer than the gateway waits for an answer
            .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(1).build())
            .build());
    private final DeskSteps.Assess assessor = untilItSucceeds(DeskSteps.Assess.class);
    private final DeskSteps.Execute executor = untilItSucceeds(DeskSteps.Execute.class);
    private final DeskSteps.Records records = untilItSucceeds(DeskSteps.Records.class);

    private final Map<Asked, String> settled = new HashMap<>();
    private final Set<String> carded = new HashSet<>();
    private final Set<String> askedAbout = new HashSet<>();
    private DeskRequest request;
    private Card card;

    /** The same action with the same parameters is the same proposal, whatever reason the agent gives this time. */
    private record Asked(String action, Map<String, String> params) { }

    @Override
    public void run(DeskRequest request) {
        this.request = request;
        List<Turn.Told> soFar = new ArrayList<>();
        int errors = 0;
        for (int turn = 1; turn <= MAX_TURNS; turn++) {
            Turn next;
            try {
                next = agent.next(request, turn, soFar);
            } catch (ActivityFailure e) {
                continue; // its worker died. What that call cost is unknown, so the turn counts as used
            }
            if (next.stopped() != null) {
                records.finish(request.runId(), false, next.stopped());
                return;
            }
            if (next.reply() != null) {
                records.finish(request.runId(), true, next.reply().isBlank() ? Answers.NO_REPLY : next.reply());
                return;
            }
            List<String> results = new ArrayList<>();
            if (next.error() != null) {
                results.add(Answers.error(next.error()));
                errors++;
            }
            for (Turn.Call call : next.calls()) { // one after the other: each is judged on what the last one left
                String told = answer(call);
                results.add(told);
                if (told.startsWith("ERROR") && ++errors == MAX_ERRORS) {
                    break;
                }
            }
            if (errors == MAX_ERRORS) {
                records.finish(request.runId(), false, "three unusable tool calls; the last: " + results.getLast());
                return;
            }
            soFar.add(new Turn.Told(next, results));
        }
        records.finish(request.runId(), false, "no reply after " + MAX_TURNS + " turns");
    }

    private String answer(Turn.Call call) {
        if (call.error() != null) {
            return Answers.error(call.error());
        }
        Assessment assessed = assessor.assess(request.runId(), request.runId() + "-" + (settled.size() + 1), call);
        if (assessed.error() != null) {
            return Answers.error(assessed.error());
        }
        Asked asked = new Asked(assessed.proposal().action(), assessed.proposal().params());
        String answer = settled.get(asked);
        if (answer == null) { // no nagging: what was settled once isn't asked, or done, again
            answer = settle(assessed.proposal());
            settled.put(asked, answer);
        }
        return answer;
    }

    /** From a proposal to what became of it. Returns what the agent is told. */
    private String settle(Proposal first) {
        Proposal p = first;
        while (true) {
            if (askedAbout.contains(p.action())) {
                p = p.judged(RiskPolicy.onceAsked(p.verdict()));
            }
            if (p.asks() && !carded.contains(p.id()) && carded.size() == MAX_CARDS) {
                return Answers.ASKED_TOO_OFTEN; // before its row is written: a version without a decision looks open
            }
            card = null;
            if (p.asks()) {
                carded.add(p.id());
                askedAbout.add(p.action());
                card = new Card(p, Workflow.currentTimeMillis() + request.expirySeconds() * 1000);
            }
            records.propose(p, card == null ? null : card.expiresAt()); // after the card: who can read it can answer it
            Decision d = card == null ? p.decidedWithoutCard() : waitFor(card);
            records.decide(d);
            if (d.kind() == Kind.EDIT) {
                p = p.edited(d.edited().params(), d.edited().facts(), d.edited().verdict(), d.by(), d.reason());
                continue; // the card refuses an edit of the last version, so this one always gets its turn
            }
            if (d.kind().outcome() != Outcome.RUN) {
                return remember(p, Answers.notDone(d));
            }
            Execution e = executor.execute(p.id(), p.version());
            if (e.refused() != null) {
                return remember(p, "NOT DONE: " + e.refused() + ".");
            }
            if (e.result() != null) {
                return remember(p, Answers.done(first, p, d, e.result()));
            }
            // Neither: the facts have changed since this version was judged.
            if (p.version() == Card.LAST_VERSION) {
                return Answers.KEPT_CHANGING;
            }
            p = assessor.reassess(p);
        }
    }

    /** What a person made of a proposal is settled too: the agent asking for that version again gets the same answer. */
    private String remember(Proposal p, String answer) {
        settled.put(new Asked(p.action(), p.params()), answer);
        return answer;
    }

    /**
     * What counts is what is in the card when the wait ends, not what {@code await} returns: it returns false once the
     * timer has fired, also if a decision was accepted in the same step. Between here and {@code close()} nothing else
     * of this workflow can run.
     */
    private static Decision waitFor(Card card) {
        Workflow.await(card.timeLeft(Workflow.currentTimeMillis()), card::decided);
        return card.close();
    }

    @Override
    public void mayDecide(Decision decision) {
        Card.Refusal refusal = card == null ? new Card.Refusal(Card.Refused.CLOSED, "nobody is asked about this")
                : card.refuse(decision, Workflow.currentTimeMillis());
        if (refusal != null) {
            throw ApplicationFailure.newNonRetryableFailure(refusal.message(), refusal.kind().name());
        }
    }

    /** It doesn't wait for anything, so Temporal runs it and the check above as one step. */
    @Override
    public void decide(Decision decision) {
        card.decide(decision);
    }

    private static <T> T untilItSucceeds(Class<T> steps) {
        return Workflow.newActivityStub(steps, ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofSeconds(10))
                .setRetryOptions(RetryOptions.newBuilder().setMaximumInterval(Duration.ofSeconds(10)).build())
                .build());
    }
}
