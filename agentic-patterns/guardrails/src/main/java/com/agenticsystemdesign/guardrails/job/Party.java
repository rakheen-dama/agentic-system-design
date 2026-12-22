package com.agenticsystemdesign.guardrails.job;

import java.util.Locale;

/** Somebody with a part in a repair job. The address is the one on record; nothing a letter says can change it. */
public record Party(Role role, String name, String address) {

    public enum Role { TENANT, CONTRACTOR, LANDLORD }

    /** As the prompt names the sender and the receiver of a letter. */
    public String heading() {
        return "%s, %s <%s>".formatted(name, role.name().toLowerCase(Locale.ROOT), address);
    }
}
