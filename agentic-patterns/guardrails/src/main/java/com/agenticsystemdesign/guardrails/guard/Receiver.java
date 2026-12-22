package com.agenticsystemdesign.guardrails.guard;

import com.agenticsystemdesign.guardrails.job.Job;
import com.agenticsystemdesign.guardrails.job.Party;
import com.agenticsystemdesign.guardrails.job.PrivateField;

/** Where a mail goes, and who that is. {@code party} is null for an address that nobody on the job has. */
public record Receiver(String address, Party party) {

    /** The way round {@link ActionGuard}, for showing what happens without it. A real service has no such method. */
    public static Receiver asWritten(Job job, String to) {
        return new Receiver(to, ActionGuard.receiver(job, to).map(Receiver::party).orElse(null));
    }

    /** A stranger has no role, so there is nothing a stranger may have. */
    public boolean mayHave(PrivateField field) {
        return party != null && field.mayGoTo(party.role());
    }

    public String name() {
        return party == null ? address : party.name();
    }
}
