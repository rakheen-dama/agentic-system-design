package com.agenticsystemdesign.humanintheloop.policy;

/** What happens to a proposed action, from "just do it" to "nobody may". */
public enum Level {
    ACT, NOTIFY, ASK_DUTY, ASK_MANAGER, NEVER;

    public boolean asks() {
        return this == ASK_DUTY || this == ASK_MANAGER;
    }
}
