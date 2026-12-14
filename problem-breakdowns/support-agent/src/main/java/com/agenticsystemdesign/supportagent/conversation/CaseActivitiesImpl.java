package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.AgentProperties;
import com.agenticsystemdesign.supportagent.AgentProperties.CaseLimits;
import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.CaseRef;
import com.agenticsystemdesign.supportagent.cases.CaseStore;
import com.agenticsystemdesign.supportagent.cases.EventDraft;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.cases.EvidenceStore;
import com.agenticsystemdesign.supportagent.cases.Owner;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.ActionUpdate;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.ConfirmCommand;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.EvidenceCommand;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow.RepDecision;
import com.agenticsystemdesign.supportagent.gateway.BudgetLedger;
import com.agenticsystemdesign.supportagent.handoff.SupportPlatform;
import com.agenticsystemdesign.supportagent.resolution.ActionStatus;
import com.agenticsystemdesign.supportagent.resolution.ActionView;
import com.agenticsystemdesign.supportagent.resolution.Resolution;
import io.temporal.activity.Activity;
import io.temporal.failure.ApplicationFailure;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * The case workflow's activities: each one delegates to a port or to one of this package's helpers ({@link Router},
 * {@link Compactor}, {@link ModelStep}, {@link ToolRunner}). Every method is safe to retry: appends are idempotent by
 * their dedupe keys, and the Resolution Service's transitions are idempotent by the action. A refusal from it
 * (IllegalArgumentException, IllegalStateException) becomes a non-retryable {@code Refused} failure, which the
 * workflow turns into a failed Update with that message.
 */
@Component
class CaseActivitiesImpl implements CaseActivities {

    private final CaseStore cases;
    private final CaseEventLog log;
    private final CaseEventWriter writer;
    private final EvidenceStore evidence;
    private final Resolution resolution;
    private final SupportPlatform platform;
    private final BudgetLedger budgets;
    private final AgentProperties properties;
    private final Router router;
    private final Compactor compactor;
    private final ModelStep modelStep;
    private final ToolRunner tools;

    CaseActivitiesImpl(CaseStore cases, CaseEventLog log, CaseEventWriter writer, EvidenceStore evidence, Resolution resolution,
                       SupportPlatform platform, BudgetLedger budgets, AgentProperties properties, Router router,
                       Compactor compactor, ModelStep modelStep, ToolRunner tools) {
        this.cases = cases;
        this.log = log;
        this.writer = writer;
        this.evidence = evidence;
        this.resolution = resolution;
        this.platform = platform;
        this.budgets = budgets;
        this.properties = properties;
        this.router = router;
        this.compactor = compactor;
        this.modelStep = modelStep;
        this.tools = tools;
    }

    @Override
    public CaseSnapshot load(String caseId) {
        CaseRef ref = cases.find(caseId).orElseThrow(() -> new IllegalArgumentException("no case " + caseId));
        CaseLimits l = properties.caseLimits();
        // The case's cap, set once (a restart doesn't refill it). On Claude the opt-in cap applies too; the lower wins.
        var cap = "anthropic".equals(properties.model().provider())
                ? l.budgetUsd().min(properties.anthropic().caseBudgetUsd()) : l.budgetUsd();
        budgets.open(caseId, cap);
        return new CaseSnapshot(ref.caseId(), ref.customerId(), ref.owner(), ref.repId(),
                new Limits(l.maxSteps(), l.turnTimeout().toMillis(), l.repairLimit(), l.repeatNudgeAt(),
                        l.repeatStopAt(), l.stalledTurns(), l.continueAsNewAfter()));
    }

    @Override
    public long append(NewEvent event) {
        return log.append(new EventDraft(event.caseId(), EventType.ofWire(event.type()), event.author(),
                event.dedupeKey(), writer.parse(event.payloadJson()))).seq();
    }

    @Override
    public void setOwner(String caseId, Owner owner, String repId, String noticeCode) {
        changeOwner(caseId, owner, repId, noticeCode, switch (noticeCode == null ? "" : noticeCode) {
            case "REP_JOINED" -> Prompts.REP_JOINED;
            case "REP_LEFT" -> Prompts.REP_LEFT;
            default -> noticeCode;
        });
    }

    @Override
    public RouteDecision route(TurnRef turn) {
        return router.route(turn);
    }

    @Override
    public CompactResult compact(TurnRef turn) {
        return compactor.compact(turn);
    }

    @Override
    public AgentStep agentStep(AgentStepRequest request) {
        return modelStep.run(request);
    }

    @Override
    public ToolOutcome runTool(ToolInvocation invocation) {
        return tools.run(invocation);
    }

    @Override
    public long fileEvidence(String caseId, EvidenceCommand c) {
        var filed = evidence.file(c.evidenceId(), caseId, c.customerId(), c.orderId(), c.itemId(), c.text());
        return writer.append(caseId, EventType.EVIDENCE_FILED, "customer:" + c.customerId(),
                "evidence/" + filed.evidenceId(), "evidence_id", filed.evidenceId(), "order_id", filed.orderId(),
                "item_id", filed.itemId(), "text", filed.text()).seq();
    }

    @Override
    public ActionUpdate confirm(String caseId, ConfirmCommand c, boolean repOwnsCase) {
        return recorded(caseId, "", () -> c.accept()
                ? resolution.confirm(caseId, c.customerId(), c.actionId(), c.bindingHash(), repOwnsCase)
                : resolution.decline(caseId, c.customerId(), c.actionId()));
    }

    @Override
    public ActionUpdate repDecide(String caseId, RepDecision d) {
        return recorded(caseId, "", () -> resolution.repDecide(caseId, d.repId(), d.actionId(), d.approve(),
                d.note()));
    }

    @Override
    public ActionUpdate review(String caseId, String actionId, String detail) {
        return recorded(caseId, "", () -> resolution.markForReview(actionId, detail));
    }

    @Override
    public ActionUpdate holdForRep(String caseId, String actionId) {
        return recorded(caseId, "", () -> resolution.holdForPerson(actionId));
    }

    @Override
    public ActionUpdate submit(String caseId, String actionId) {
        return recorded(caseId, "", () -> resolution.submit(actionId));
    }

    @Override
    public ActionUpdate refresh(String caseId, String actionId) {
        return recorded(caseId, "", () -> resolution.refresh(actionId));
    }

    @Override
    public void assignRep(String caseId, String repId) {
        platform.assign(caseId, repId);
        changeOwner(caseId, Owner.REP, repId, "REP_JOINED", Prompts.REP_JOINED);
    }

    @Override
    public void releaseRep(String caseId, String repId) {
        platform.release(caseId, repId);
        changeOwner(caseId, Owner.AI, null, "REP_LEFT", Prompts.REP_LEFT);
    }

    /** The owner projection, an {@code owner.changed} event and, if given, a harness notice. */
    private void changeOwner(String caseId, Owner owner, String repId, String noticeCode, String noticeText) {
        cases.setOwner(caseId, owner, repId);
        String key = "owner/" + attemptScope();
        writer.append(caseId, EventType.OWNER_CHANGED, "harness", key, "owner", owner.name(), "rep_id", repId);
        if (noticeCode != null) {
            writer.append(caseId, EventType.SYSTEM_NOTICE, "harness", key + "/notice", "code", noticeCode,
                    "text", noticeText);
        }
    }

    /** Stable across retries of one activity, different for every scheduled activity: a dedupe key scope. */
    private static String attemptScope() {
        var info = Activity.getExecutionContext().getInfo();
        return info.getWorkflowRunId() + "/" + info.getActivityId();
    }

    /** Runs a Resolution transition, records it as an {@code action.updated} event, and turns a refusal into one. */
    private ActionUpdate recorded(String caseId, String keySuffix, Supplier<ActionView> transition) {
        ActionView view;
        try {
            view = transition.get();
        } catch (IllegalArgumentException | IllegalStateException refused) {
            throw ApplicationFailure.newNonRetryableFailure(refused.getMessage(), "Refused");
        }
        // One event per transition: a status reached twice (SUBMITTING after a rep's hold) is shown twice; a retried
        // activity after the same transition finds the same key (same updated_at) and appends nothing.
        writer.actionUpdated(caseId, view, "action/" + view.actionId() + "/" + view.status() + "/"
                + view.updatedAt().toEpochMilli() + keySuffix);
        return new ActionUpdate(view.actionId(), view.status().name(), view.detail());
    }
}
