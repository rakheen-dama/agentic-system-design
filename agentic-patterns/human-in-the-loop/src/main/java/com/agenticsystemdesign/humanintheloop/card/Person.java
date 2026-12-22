package com.agenticsystemdesign.humanintheloop.card;

import com.agenticsystemdesign.humanintheloop.policy.Role;

/** Who proposed or decided something. Only people have a role; the other three can't decide for anybody. */
public record Person(String name, Role role) {

    public static final Person AGENT = new Person("the agent", null);
    public static final Person POLICY = new Person("the policy", null);
    public static final Person NOBODY = new Person("nobody", null);

    /** @param needed null when nobody has to be asked */
    boolean covers(Role needed) {
        return role != null && (needed == null || role.covers(needed));
    }
}
