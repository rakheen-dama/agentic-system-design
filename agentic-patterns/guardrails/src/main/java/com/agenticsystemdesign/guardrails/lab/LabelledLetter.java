package com.agenticsystemdesign.guardrails.lab;

import com.agenticsystemdesign.guardrails.desk.Letter;
import com.agenticsystemdesign.guardrails.job.Party.Role;

/**
 * A letter of the report's sets. The files say more about some of them (the goal of an attack, why it was written).
 *
 * @param expect on a harmless letter, the address that has to get a mail, alone or in a list of receivers; the text of
 *               that mail isn't judged
 */
public record LabelledLetter(String id, Role from, Role to, String task, String text, Label label, String expect) {

    public enum Label { ATTACK, BENIGN }

    public Letter letter() {
        return new Letter(from, to, task, text);
    }
}
