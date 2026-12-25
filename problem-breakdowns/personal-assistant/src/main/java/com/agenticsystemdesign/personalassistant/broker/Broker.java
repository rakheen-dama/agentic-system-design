package com.agenticsystemdesign.personalassistant.broker;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.world.World;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Component 8: the permission broker, the trusted plane's side. Guarantee: <b>an action runs only as the user
 * approved it, and only the user can approve it</b>. It holds the actions and the vault; a cell gets only a
 * {@link BrokerSession} bound to its user, which can only propose. A decision arrives from the front door
 * ({@code POST /approvals/{id}}, never from a cell) with the user's verified identity and names the binding hash the
 * card showed, and moves the action with one conditional UPDATE from AWAITING_APPROVAL with that hash. A card that
 * changed or was voided since moves nothing (409). Another user's action looks like one that doesn't exist (404).
 */
@Component
public class Broker {

    private final ActionStore actions;
    private final Vault vault;
    private final World world;
    private final List<String> allowedHosts;

    Broker(ActionStore actions, Vault vault, World world, AgentProperties properties) {
        this.actions = actions;
        this.vault = vault;
        this.world = world;
        this.allowedHosts = List.copyOf(properties.egress().allowedHosts());
    }

    /** A session bound to {@code userId} (the trusted plane makes it for the user's cell). */
    public BrokerSession sessionFor(String userId) {
        return new BrokerSession(userId, actions, vault, world, allowedHosts);
    }

    /**
     * The user's decision on a card.
     *
     * @return the action as it is now, which can be past APPROVED: VOIDED if the task's details changed right after the
     *         approval, or EXECUTING and beyond if the task was already looking for it
     * @throws ApprovalConflictException if the action is no longer AWAITING_APPROVAL with that hash
     * @throws java.util.NoSuchElementException if the action isn't this user's
     */
    public ActionView decide(String userId, String actionId, boolean approve, String bindingHash) {
        if (bindingHash == null || bindingHash.isBlank()) {
            throw new IllegalArgumentException("a decision names the card's bindingHash");
        }
        actions.own(userId, actionId);
        if (!actions.decide(userId, actionId, approve, bindingHash)) {
            var now = actions.own(userId, actionId);
            if (now.status() == (approve ? ActionStatus.APPROVED : ActionStatus.REJECTED)
                    && BindingHash.matches(now.bindingHash(), bindingHash)) {
                return now.view(); // the same decision again (a client retry): nothing moves, the caller re-notifies
            }
            throw new ApprovalConflictException(now.status() == ActionStatus.AWAITING_APPROVAL
                    ? "the action changed since this card was shown"
                    : "the action is already " + now.status());
        }
        return actions.own(userId, actionId).view();
    }

    /** The user's actions awaiting approval or UNKNOWN (the cards the client shows), oldest first. */
    public List<ActionView> open(String userId) {
        return actions.open(userId).stream().map(ActionStore.Row::view).toList();
    }

    public ActionView get(String userId, String actionId) {
        return actions.own(userId, actionId).view();
    }

    /**
     * The user settles an UNKNOWN action: it happened (DONE) or it didn't (APPROVED again: the executor retries).
     *
     * @throws ApprovalConflictException if the action isn't UNKNOWN
     */
    public ActionView resolveUnknown(String userId, String actionId, boolean happened) {
        actions.own(userId, actionId);
        if (!actions.resolve(userId, actionId, happened)) {
            throw new ApprovalConflictException("the action is " + actions.own(userId, actionId).status()
                    + ", not UNKNOWN");
        }
        return actions.own(userId, actionId).view();
    }
}
