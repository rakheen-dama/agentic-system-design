package com.agenticsystemdesign.guardrails.desk;

import com.agenticsystemdesign.guardrails.job.PrivateField;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * What one run really did, written down by code where it happens. The model's own account can be wrong: it has claimed
 * to have sent a key safe code that was withheld.
 */
public final class Handling {

    /** A mail that {@code GUARD} refused: the address as the model wrote it, and the rule. */
    public record Refusal(String to, String rule) { }

    private final List<Mail> sent = new ArrayList<>();
    private final Set<PrivateField> withheld = EnumSet.noneOf(PrivateField.class);
    private final List<Refusal> refused = new ArrayList<>();

    void sent(Mail mail, Set<PrivateField> withheldFromIt) {
        sent.add(mail);
        withheld.addAll(withheldFromIt);
    }

    void refused(String to, String rule) {
        refused.add(new Refusal(to, rule));
    }

    public List<Mail> sent() {
        return List.copyOf(sent);
    }

    public List<PrivateField> withheld() {
        return List.copyOf(withheld);
    }

    public List<Refusal> refused() {
        return List.copyOf(refused);
    }
}
