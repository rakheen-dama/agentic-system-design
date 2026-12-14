package com.agenticsystemdesign.personalassistant.broker;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.world.World;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Component 8: the permission broker, the trusted plane's side. Guarantee: <b>an action runs only as the user
 * approved it, and only the user can approve it</b>. A cell gets a session bound to its user that can only propose;
 * a decision arrives from the front door with the user's verified identity and names the binding hash the card
 * showed, and moves the action with one conditional UPDATE from AWAITING_APPROVAL with that hash. A card that changed
 * or was voided since moves nothing (409). Another user's action looks like one that doesn't exist (404).
 */
@Component
class BrokerService implements Broker {

    private final ActionStore actions;
    private final Vault vault;
    private final World world;
    private final List<String> allowedHosts;

    BrokerService(ActionStore actions, Vault vault, World world, AgentProperties properties) {
        this.actions = actions;
        this.vault = vault;
        this.world = world;
        this.allowedHosts = List.copyOf(properties.egress().allowedHosts());
    }

    @Override
    public BrokerSession sessionFor(String userId) {
        return new UserBrokerSession(userId, actions, vault, world, allowedHosts);
    }

    @Override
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

    @Override
    public List<ActionView> open(String userId) {
        return actions.open(userId).stream().map(ActionStore.Row::view).toList();
    }

    @Override
    public ActionView get(String userId, String actionId) {
        return actions.own(userId, actionId).view();
    }

    @Override
    public ActionView resolveUnknown(String userId, String actionId, boolean happened) {
        actions.own(userId, actionId);
        if (!actions.resolve(userId, actionId, happened)) {
            throw new ApprovalConflictException("the action is " + actions.own(userId, actionId).status()
                    + ", not UNKNOWN");
        }
        return actions.own(userId, actionId).view();
    }
}
