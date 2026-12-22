package com.agenticsystemdesign.humanintheloop.policy;

/** Who is on duty. A manager may decide everything that the duty desk may. */
public enum Role {
    DUTY, MANAGER;

    public boolean covers(Role needed) {
        return compareTo(needed) >= 0;
    }
}
