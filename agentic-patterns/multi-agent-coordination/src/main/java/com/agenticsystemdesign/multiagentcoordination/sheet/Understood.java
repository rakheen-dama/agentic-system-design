package com.agenticsystemdesign.multiagentcoordination.sheet;

/**
 * What the one who chose had understood of the letter.
 *
 * @param fields what it filled in, in words of ours
 * @param words  its own sentence, or hers as it copied it. It can hold anything: {@code PlanReport} prints it in quotes
 */
public record Understood(String fields, String words) {

    public static final Understood BY_HAND = new Understood("", "");
}
