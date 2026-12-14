package com.agenticsystemdesign.personalassistant.broker;

import com.agenticsystemdesign.personalassistant.world.World;
import com.agenticsystemdesign.personalassistant.world.World.Busy;
import com.agenticsystemdesign.personalassistant.world.World.CalendarEvent;
import com.agenticsystemdesign.personalassistant.world.WorldException;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * The broker as one user's cell sees it. The user is fixed when the trusted plane makes the session, every action
 * query is filtered by that user, and every credential is read from the vault for that user only, so nothing a cell
 * passes in reaches another user's actions or accounts. Reads go straight through; pages go through the egress
 * rules, anonymously; anything that changes the world becomes an action (the agent proposes, never acts).
 */
final class UserBrokerSession implements BrokerSession {

    private final String userId;
    private final ActionStore actions;
    private final Vault vault;
    private final World world;
    private final List<String> allowedHosts;

    UserBrokerSession(String userId, ActionStore actions, Vault vault, World world, List<String> allowedHosts) {
        this.userId = userId;
        this.actions = actions;
        this.vault = vault;
        this.world = world;
        this.allowedHosts = allowedHosts;
    }

    @Override
    public String userId() {
        return userId;
    }

    @Override
    public List<CalendarEvent> calendarEvents(Instant from, Instant to) {
        return world.events(vault.secret(userId, "calendar"), from, to);
    }

    @Override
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

    /** The egress proxy: a read is fetched without the user's session; a submit is held as an action. */
    @Override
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

    @Override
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

    @Override
    public ActionView status(String actionId) {
        return actions.own(userId, actionId).view();
    }

    @Override
    public List<ActionView> voidPending(String taskId, String reason) {
        ownTask(taskId);
        actions.ofTask(userId, taskId).forEach(a -> actions.voidIfPending(userId, a.actionId(), reason));
        return actions.ofTask(userId, taskId).stream().map(ActionStore.Row::view).toList();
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
