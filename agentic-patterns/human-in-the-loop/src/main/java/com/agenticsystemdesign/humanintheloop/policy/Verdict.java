package com.agenticsystemdesign.humanintheloop.policy;

/** @param rule the rule that matched, as a part of a sentence: the card and the agent are told it in these words */
public record Verdict(Level level, String rule) {

    /** Who has to decide, or null when nobody is asked. */
    public Role role() {
        return switch (level) {
            case ASK_DUTY -> Role.DUTY;
            case ASK_MANAGER -> Role.MANAGER;
            case ACT, NOTIFY, NEVER -> null;
        };
    }
}
