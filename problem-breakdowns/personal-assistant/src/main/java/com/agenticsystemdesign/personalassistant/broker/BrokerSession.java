package com.agenticsystemdesign.personalassistant.broker;

import com.agenticsystemdesign.personalassistant.world.World;
import com.agenticsystemdesign.personalassistant.world.World.Busy;
import com.agenticsystemdesign.personalassistant.world.World.CalendarEvent;
import com.agenticsystemdesign.personalassistant.world.WorldException;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * The broker as one user's cell sees it: the only way a cell reaches a connected app, a website or an action. The
 * user is fixed when the trusted plane makes the session, every action query is filtered by that user, and every
 * credential is read from the vault for that user only (the session holds none), so nothing a cell passes in reaches
 * another user's actions or accounts. Reads go straight through; pages go through the egress rules, anonymously;
 * anything that changes the world becomes an action (the agent proposes, never acts).
 */
public final class BrokerSession {

    private final String userId;
    private final ActionStore actions;
    private final Vault vault;
    private final World world;
    private final List<String> allowedHosts;

    BrokerSession(String userId, ActionStore actions, Vault vault, World world, List<String> allowedHosts) {
        this.userId = userId;
        this.actions = actions;
        this.vault = vault;
        this.world = world;
        this.allowedHosts = allowedHosts;
    }

    public String userId() {
        return userId;
    }

    /** The user's own calendar (a read: no approval). */
    public List<CalendarEvent> calendarEvents(Instant from, Instant to) {
        return world.events(vault.secret(userId, "calendar"), from, to);
    }

    /**
     * When {@code person} (a name or email of someone who shares their calendar with the user) is busy.
     *
     * @throws IllegalArgumentException if no such person shares with the user
     */
    public List<Busy> freeBusy(String person, Instant from, Instant to) {
        try {
            return world.freeBusy(vault.secret(userId, "calendar"), person, from, to);
        } catch (WorldException e) {
            if (e.kind() == WorldException.Kind.BAD_REQUEST) {
                throw new IllegalArgumentException(e.getMessage());
            }
            throw e;
        }
    }

    /**
     * The egress proxy. A GET to an allowlisted host returns the page, fetched without the user's session; a form
     * submit becomes a WEB_FORM action awaiting approval; anything else is refused.
     */
    public WebResponse fetch(String taskId, String callId, WebRequest request) {
        var decision = EgressRules.decide(request, allowedHosts);
        return switch (decision.verdict()) {
            case READ -> {
                World.Page page = world.fetch("GET", request.url(), Map.of(), null); // anonymous: no cookie
                yield WebResponse.page(request.url(), page.status(), page.html());
            }
            case SUBMIT -> WebResponse.held(request.url(), propose(new ActionProposal(taskId, callId,
                    ActionKind.WEB_FORM, ActionParams.webForm(request.url(), request.form()))));
            case REFUSE -> WebResponse.refused(request.url(), decision.reason());
        };
    }

    /** Records an action the agent asked for; the broker decides if it needs the user's approval. */
    public ActionView propose(ActionProposal proposal) {
        ownTask(proposal.taskId());
        Map<String, String> params = ActionParams.validate(proposal.kind(), proposal.params());
        if (proposal.kind() == ActionKind.WEB_FORM && EgressRules.decide(
                new WebRequest("POST", params.get(ActionParams.URL), Map.of()), allowedHosts).verdict()
                != EgressRules.Verdict.SUBMIT) {
            throw new IllegalArgumentException("forms can be sent only to the sites the assistant may visit");
        }
        var review = ApprovalPolicy.review(proposal.kind(), params, this::knownContact);
        return actions.insert(userId, proposal, params, review).view();
    }

    public ActionView status(String actionId) {
        return actions.own(userId, actionId).view();
    }

    /**
     * The task's details changed: every one of its actions still AWAITING_APPROVAL or APPROVED (not yet executing)
     * is VOIDED, each with a conditional UPDATE, so an approval racing this void either lands first (and is voided
     * with it) or finds the action VOIDED. Actions already EXECUTING or settled are returned untouched.
     *
     * @return the task's actions after the void (voided ones and the ones it couldn't touch)
     */
    public List<ActionView> voidPending(String taskId, String reason) {
        ownTask(taskId);
        actions.ofTask(userId, taskId).forEach(a -> actions.voidIfPending(userId, a.actionId(), reason));
        return actions.ofTask(userId, taskId).stream().map(ActionStore.Row::view).toList();
    }

    /** The task's actions the executor still has to drive: APPROVED (not started) or EXECUTING (not settled). */
    public List<ActionView> runnable(String taskId) {
        ownTask(taskId);
        return actions.ofTask(userId, taskId).stream().map(ActionStore.Row::view)
                .filter(a -> a.status() == ActionStatus.APPROVED || a.status() == ActionStatus.EXECUTING).toList();
    }

    /** Someone the user has written to through the assistant, or who shares their calendar with the user. */
    private boolean knownContact(String address) {
        if (actions.hasWrittenTo(userId, address)) {
            return true;
        }
        try {
            Instant now = world.clock().instant();
            world.freeBusy(vault.secret(userId, "calendar"), address, now, now); // an empty window: only "shares?"
            return true;
        } catch (WorldException | IllegalStateException e) {
            return false;
        }
    }

    /**
     * A task id names its user ({@code <userId>-<seq>}; user ids have no hyphen), so a session can't file an action
     * under, or void, another user's task: the decision's wake-up then always reaches this user's task.
     */
    private void ownTask(String taskId) {
        if (taskId == null || !taskId.startsWith(userId + "-")) {
            throw new IllegalArgumentException("task " + taskId + " is not this user's");
        }
    }
}
