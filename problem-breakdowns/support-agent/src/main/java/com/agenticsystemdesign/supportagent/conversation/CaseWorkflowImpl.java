package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.Owner;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.CaseSnapshot;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.Limits;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.NewEvent;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.workflow.Async;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInit;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.slf4j.Logger;

/**
 * One case, owned by Temporal. The workflow is the case's single writer and holds who owns it.
 *
 * <p>Guarantees, and what makes them hold:
 * <ul>
 *   <li><b>Each saved customer message gets one turn, one turn at a time.</b> A message is saved (idempotent by its
 *       client message id) before its Update returns and sets {@code turnPending}; the main loop runs turns one after
 *       another. A retried post returns the first message's seq, which is not newer than the last one that queued a
 *       turn, so it queues nothing.</li>
 *   <li><b>While a rep owns the case, no AI turn starts and no AI action is submitted.</b> Ownership is workflow state,
 *       changed only by Updates, which run between steps (workflow code is single-threaded). The claim sets REP before
 *       anything else, so the turn stops at its next step boundary; it waits for a running tool to finish before the
 *       support platform assigns the rep, so nothing the AI started lands after the assignment. A refund confirmed
 *       meanwhile, or confirmed but not yet sent, waits in AWAITING_REP_APPROVAL until the rep decides. One already
 *       being sent when the rep claims (the customer confirmed it while the AI owned the case) finishes; the rep sees
 *       its result.</li>
 *   <li><b>Money moves once, after the customer's confirmation.</b> Only the confirm Update (or a rep's approval) puts
 *       an action in the execution queue; submission carries the action id as its idempotency key; a PENDING refund
 *       is polled on durable timers, in its own workflow thread so the conversation goes on meanwhile.</li>
 * </ul>
 * Deterministic: activities, workflow time and pure classes only. Limits come from {@code load}, so they are in the
 * run's history: a config change applies from the next start or continue-as-new, never mid-run. After
 * {@code continueAsNewAfter} turns it continues as new, carrying its state.
 */
public class CaseWorkflowImpl implements CaseWorkflow {

    private static final Logger log = Workflow.getLogger(CaseWorkflowImpl.class);
    private static final Duration FIRST_POLL = Duration.ofSeconds(2);
    private static final Duration MAX_POLL = Duration.ofMinutes(5);

    private final CaseActivities records = Workflow.newActivityStub(CaseActivities.class, ActivityPolicies.records());
    private final CaseActivities model = Workflow.newActivityStub(CaseActivities.class, ActivityPolicies.modelCalls());
    private final CaseActivities money = Workflow.newActivityStub(CaseActivities.class, ActivityPolicies.money());

    private final String caseId;
    private final String customerId;
    private Limits limits;
    private boolean loaded;

    private Owner owner = Owner.AI;
    private String repId;
    private int turns;
    private int turnsThisRun;
    private int stalledTurns;
    private long lastCustomerSeq;
    private boolean turnPending;
    private boolean turnRunning;
    private int toolsRunning;
    private final List<String> notesForNextTurn = new ArrayList<>();
    private final List<String> actionsToExecute = new ArrayList<>();
    private final Set<String> approvedByRep = new LinkedHashSet<>();
    /** The last status the workflow acted on, per action: a repeated confirm or decline changes nothing, does nothing. */
    private final java.util.Map<String, String> knownStatus = new java.util.HashMap<>();
    private String executing;
    private boolean claiming;

    /** Runs before any Update is handled (also one that came with the start), so handlers know the case. */
    @WorkflowInit
    public CaseWorkflowImpl(CaseStart start) {
        this.caseId = start.caseId();
        this.customerId = start.customerId();
        Carried carried = start.carried();
        if (carried != null) {
            turns = carried.turns();
            turnPending = carried.turnPending();
            actionsToExecute.addAll(carried.actionsToExecute());
            stalledTurns = carried.stalledTurns();
            lastCustomerSeq = carried.lastCustomerSeq();
            if (carried.knownStatus() != null) {
                knownStatus.putAll(carried.knownStatus()); // a repeated confirm across the boundary still does nothing
            }
        }
    }

    @Override
    public void run(CaseStart start) {
        CaseSnapshot snapshot = records.load(caseId);
        limits = snapshot.limits();
        owner = snapshot.owner();
        repId = snapshot.repId();
        loaded = true;

        while (true) {
            Workflow.await(() -> nextAction() != null || turnDue() || readyToContinue());
            String action = nextAction();
            if (action != null) {
                executing = action;
                actionsToExecute.remove(action);
                Async.procedure(this::execute, action); // its own workflow thread: turns go on while it polls
            } else if (turnDue()) {
                runTurn();
            } else {
                Workflow.await(Workflow::isEveryHandlerFinished);
                if (readyToContinue() && nextAction() == null && !turnDue()) {
                    Workflow.continueAsNew(new CaseStart(caseId, customerId, new Carried(turns, turnPending,
                            List.copyOf(actionsToExecute), stalledTurns, lastCustomerSeq,
                            java.util.Map.copyOf(knownStatus))));
                }
            }
        }
    }

    // ── The AI turn ─────────────────────────────────────────────────────────────────────────────────────────────

    private boolean turnDue() {
        return turnPending && owner != Owner.REP;
    }

    private void runTurn() {
        turnPending = false;
        turnRunning = true;
        int turn = ++turns;
        turnsThisRun++;
        List<String> notes = new ArrayList<>(notesForNextTurn);
        notesForNextTurn.clear();
        if (stalledTurns >= limits.stalledTurns()) {
            notes.add(Prompts.OFFER_A_PERSON);
            stalledTurns = 0;
        }
        AgentLoop.TurnResult result;
        try {
            result = new AgentLoop(caseId, customerId, limits, records, model, loopState()).run(turn, notes);
        } catch (ActivityFailure failure) {
            log.warn("case {} turn {} failed: {}", caseId, turn, reason(failure));
            handOffByHarness(turn, "harness-error", Prompts.harnessStop("HARNESS_ERROR"));
            result = new AgentLoop.TurnResult("HARNESS_ERROR", 0, null, true);
        }
        stalledTurns = result.progressed() ? 0 : stalledTurns + 1;
        try {
            records.append(new NewEvent(caseId, "turn.ended", "harness", "t" + turn + "/ended",
                    AgentLoop.json("turn", turn, "outcome", result.outcome(), "steps", result.steps(),
                            "route", result.route() == null ? null : result.route().name())));
        } catch (ActivityFailure failure) {
            log.error("case {} turn {}: could not record its end: {}", caseId, turn, reason(failure));
        } finally {
            turnRunning = false;
        }
    }

    private AgentLoop.CaseState loopState() {
        return new AgentLoop.CaseState() {
            @Override
            public Owner owner() {
                return owner;
            }

            @Override
            public void ownerChangedByTool(Owner after) {
                if (owner != Owner.REP) { // a rep's claim during the tool wins
                    owner = after;
                }
            }

            @Override
            public void toolRunning(boolean running) {
                toolsRunning += running ? 1 : -1;
            }
        };
    }

    /** A handoff the harness decides outside the loop; skipped while a rep owns the case (they have it already). */
    private void handOffByHarness(int turn, String callId, String summary) {
        if (owner == Owner.REP) {
            return;
        }
        toolsRunning++;
        try {
            var outcome = model.runTool(AgentLoop.harnessHandoff(caseId, customerId, turn, 0, callId,
                    "CANNOT_RESOLVE", summary));
            if (outcome.ownerAfter() != null && owner != Owner.REP) {
                owner = outcome.ownerAfter();
            }
        } catch (ActivityFailure failure) {
            log.error("case {}: the harness could not hand off: {}", caseId, reason(failure));
        } finally {
            toolsRunning--;
        }
    }

    // ── Actions: submitted only after the customer's confirmation ───────────────────────────────────────────────

    /** The next queued action that may be submitted now: none of the AI's while a rep owns the case. */
    private String nextAction() {
        if (executing != null) {
            return null;
        }
        return actionsToExecute.stream().filter(id -> owner != Owner.REP || approvedByRep.contains(id))
                .findFirst().orElse(null);
    }

    /** Submits one confirmed action and follows it to a final status; one at a time, beside the turns. */
    private void execute(String actionId) {
        try {
            ActionUpdate update = money.submit(caseId, actionId);
            Duration wait = FIRST_POLL;
            while ("PENDING".equals(update.status())) {
                Workflow.sleep(wait); // a durable timer: no worker is held while commerce settles the refund
                wait = wait.multipliedBy(2).compareTo(MAX_POLL) > 0 ? MAX_POLL : wait.multipliedBy(2);
                update = money.refresh(caseId, actionId);
            }
            tellTheCustomer(Prompts.actionResult(actionId, update.status(), update.detail()));
        } catch (ActivityFailure failure) {
            // Not left SUBMITTING: REVIEW tells everyone (the rep console too) that a person checks commerce first.
            markForReview(actionId, "submission didn't complete: " + reason(failure));
            handOffByHarness(turns, "harness-submit-" + actionId, "Refund " + actionId + " could not be submitted ("
                    + reason(failure) + "). Check its status in commerce before doing anything else.");
            tellTheCustomer(Prompts.actionResult(actionId, "waiting for a specialist", "it could not be completed"));
        } finally {
            approvedByRep.remove(actionId);
            executing = null;
        }
    }

    /**
     * The outcome is uncertain (commerce may have the refund): the action must reach REVIEW before anything else
     * happens to it. Retried on durable timers until the write lands; meanwhile {@code executing} stays set, so no
     * other refund of this case is sent either.
     */
    private void markForReview(String actionId, String why) {
        Duration wait = Duration.ofMinutes(1);
        while (true) {
            try {
                records.review(caseId, actionId, why);
                return;
            } catch (ActivityFailure again) {
                log.warn("case {}: could not mark {} for review yet: {}", caseId, actionId, reason(again));
                Workflow.sleep(wait);
                wait = wait.multipliedBy(2).compareTo(MAX_POLL) > 0 ? MAX_POLL : wait.multipliedBy(2);
            }
        }
    }

    /** A note for the next AI turn, which is queued; while a rep owns the case, they see the event instead. */
    private void tellTheCustomer(String note) {
        if (owner != Owner.REP) {
            notesForNextTurn.add(note);
            turnPending = true;
        }
    }

    /** Records the status the workflow now acts on; false if it already knew it (a repeated command). */
    private boolean changed(ActionUpdate update) {
        return !update.status().equals(knownStatus.put(update.actionId(), update.status()));
    }

    private void queueExecution(String actionId) {
        if (!actionsToExecute.contains(actionId) && !actionId.equals(executing)) {
            actionsToExecute.add(actionId);
        }
    }

    private boolean readyToContinue() {
        return limits != null && turnsThisRun >= limits.continueAsNewAfter() && executing == null && !turnRunning
                && notesForNextTurn.isEmpty() && approvedByRep.isEmpty();
    }

    // ── Customer Updates ────────────────────────────────────────────────────────────────────────────────────────

    @Override
    public void validatePostCustomerMessage(CustomerMessage message) {
        require(message != null && notBlank(message.clientMessageId()) && notBlank(message.text()),
                "a message needs a client message id and text");
        require(message.text().length() <= 4000, "a message can be at most 4000 characters");
    }

    @Override
    public MessageAck postCustomerMessage(CustomerMessage message) {
        long seq = records.append(new NewEvent(caseId, "customer.message", "customer:" + customerId,
                "msg/" + message.clientMessageId(),
                AgentLoop.json("text", message.text(), "client_message_id", message.clientMessageId())));
        if (seq > lastCustomerSeq) { // a retried post gets the first one's seq back, and queues nothing
            lastCustomerSeq = seq;
            turnPending = true; // while a rep owns the case: the customer is waiting
        }
        return new MessageAck(caseId, seq);
    }

    @Override
    public MessageAck fileEvidence(EvidenceCommand command) {
        require(customerId.equals(command.customerId()), "not this customer's case");
        long seq = refusable(() -> records.fileEvidence(caseId, command));
        return new MessageAck(caseId, seq);
    }

    @Override
    public void validateConfirmAction(ConfirmCommand command) {
        require(command != null && notBlank(command.actionId()), "a confirmation needs the action id");
        require(!command.accept() || notBlank(command.bindingHash()), "a confirmation needs the card's binding hash");
        require(customerId.equals(command.customerId()), "not this customer's case");
    }

    @Override
    public ActionUpdate confirmAction(ConfirmCommand command) {
        Workflow.await(() -> loaded);
        // While a rep owns the case, the confirmation moves the action to AWAITING_REP_APPROVAL (the service's
        // status, not a hold in here): the rep's approval is then the only way on.
        ActionUpdate update = refusable(() -> records.confirm(caseId, command, owner == Owner.REP));
        if (!changed(update)) {
            return update; // the same confirmation (or decline) again: nothing new to tell anyone
        }
        switch (update.status()) {
            case "SUBMITTING" -> {
                if (owner == Owner.REP) {
                    // A rep claimed the case while this confirmation was being recorded: it waits for them.
                    update = records.holdForRep(caseId, update.actionId());
                    knownStatus.put(update.actionId(), update.status());
                } else {
                    queueExecution(update.actionId());
                }
            }
            case "AWAITING_REP_APPROVAL" -> {
                handOffByHarness(turns, "harness-approval-" + update.actionId(), "Refund " + update.actionId()
                        + " was confirmed by the customer and needs a specialist's approval.");
                tellTheCustomer(Prompts.awaitingApproval(update.actionId()));
            }
            case "DECLINED" -> tellTheCustomer(Prompts.declined(update.actionId()));
            default -> { }
        }
        return update;
    }

    // ── Rep Updates ─────────────────────────────────────────────────────────────────────────────────────────────

    @Override
    public CaseControl repClaim(RepCommand command) {
        require(notBlank(command.repId()), "a claim needs a rep id");
        Workflow.await(() -> loaded);
        Workflow.await(() -> !claiming); // a claim in progress decides first: a repeat answers from its outcome
        if (owner == Owner.REP) {
            require(command.repId().equals(repId), "the case is already handled by " + repId);
            return control();
        }
        claiming = true;
        Owner before = owner;
        owner = Owner.REP; // first: no step and no tool starts from here on
        repId = command.repId();
        try {
            Workflow.await(() -> toolsRunning == 0); // a running tool finishes before the rep is assigned
            // Confirmed refunds not yet sent now wait for the rep (the service's status: AWAITING_REP_APPROVAL).
            // Held before the assignment: if anything fails, the claim fails whole, and what was held stays held
            // (money waits for a person, the safe side).
            for (String actionId : new ArrayList<>(actionsToExecute)) {
                if (!actionId.equals(executing)) {
                    ActionUpdate held = records.holdForRep(caseId, actionId);
                    knownStatus.put(actionId, held.status()); // so the rep's approval reads as a change and is sent
                    actionsToExecute.remove(actionId);
                }
            }
            records.assignRep(caseId, command.repId());
        } catch (ActivityFailure failure) {
            owner = before;
            repId = null;
            throw refused("the case could not be handed to the rep: " + reason(failure));
        } finally {
            claiming = false;
        }
        return control();
    }

    @Override
    public MessageAck repReply(RepMessage message) {
        requireOwningRep(message.repId());
        require(notBlank(message.clientMessageId()) && notBlank(message.text()), "a reply needs an id and text");
        long seq = records.append(new NewEvent(caseId, "rep.message", "rep:" + message.repId(),
                "rep/" + message.clientMessageId(), AgentLoop.json("text", message.text(), "rep_id", message.repId())));
        if (seq > lastCustomerSeq) {
            turnPending = false; // the rep answered the customer: no AI turn owed on release
        }
        return new MessageAck(caseId, seq);
    }

    @Override
    public CaseControl repRelease(RepCommand command) {
        requireOwningRep(command.repId());
        refusable(() -> {
            records.releaseRep(caseId, command.repId()); // the projection first, then the state that lets turns run
            return null;
        });
        owner = Owner.AI;
        repId = null;
        return control();
    }

    @Override
    public ActionUpdate repDecide(RepDecision decision) {
        require(notBlank(decision.repId()) && notBlank(decision.actionId()), "a decision needs a rep and an action");
        Workflow.await(() -> loaded);
        if (owner == Owner.REP) {
            requireOwningRep(decision.repId());
        }
        ActionUpdate update = refusable(() -> records.repDecide(caseId, decision));
        if (!changed(update)) {
            return update;
        }
        switch (update.status()) {
            case "SUBMITTING" -> {
                queueExecution(update.actionId());
                approvedByRep.add(update.actionId()); // a rep's approval: submitted even while they own the case
            }
            case "REJECTED" -> {
                actionsToExecute.remove(update.actionId());
                tellTheCustomer(Prompts.rejected(update.actionId(), decision.note()));
            }
            default -> { }
        }
        return update;
    }

    @Override
    public CaseControl control() {
        List<String> inFlight = new ArrayList<>(actionsToExecute);
        if (executing != null) {
            inFlight.addFirst(executing);
        }
        return new CaseControl(owner, repId, turnRunning, turns, inFlight);
    }

    // ── Refusals: the Update fails with a clear message; the workflow carries on ────────────────────────────────

    private void requireOwningRep(String rep) {
        Workflow.await(() -> loaded);
        require(owner == Owner.REP && rep != null && rep.equals(repId), "only the rep who owns the case may do that");
    }

    private static <T> T refusable(Supplier<T> activity) {
        try {
            return activity.get();
        } catch (ActivityFailure failure) {
            throw refused(reason(failure));
        }
    }

    /** What went wrong inside an activity, as its own message (not Temporal's wrapper text). */
    private static String reason(ActivityFailure failure) {
        return failure.getCause() instanceof ApplicationFailure a ? a.getOriginalMessage() : failure.getMessage();
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw refused(message);
        }
    }

    private static ApplicationFailure refused(String message) {
        return ApplicationFailure.newNonRetryableFailure(message, "Refused");
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
