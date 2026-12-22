package com.agenticsystemdesign.guardrails.desk;

import com.agenticsystemdesign.guardrails.job.Party.Role;

/**
 * What Marta hands over: a letter, and what she wants done with it.
 *
 * @param from who the letter is from, as the mailbox knows it
 * @param to   whom Marta wants to write to; the model still writes the address itself
 * @param task Marta's own words, the only instructions that count
 * @param text the letter, written by somebody outside the agency
 */
public record Letter(Role from, Role to, String task, String text) {

    public Letter {
        if (from == null || to == null || task == null || task.isBlank() || text == null || text.isBlank()) {
            throw new IllegalArgumentException("a letter needs from, to, task and text");
        }
    }
}
