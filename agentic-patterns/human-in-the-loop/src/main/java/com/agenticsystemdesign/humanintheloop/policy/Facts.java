package com.agenticsystemdesign.humanintheloop.policy;

/**
 * What an action would do, read from the system and never from what the agent says about it.
 *
 * @param basis              the row version these facts were read from, such as "BW-3107@4": any change to the order
 *                           changes it, so facts are equal only while nothing has happened in between
 * @param refundedAfterPence refunded on the order in all, once this action has run: £24 after £36 counts as £60
 * @param leftAfterPence     what would then be left of what the customer paid
 * @param reversible         whether staff could undo it
 * @param people             how many customers notice it
 */
public record Facts(String basis, long refundedAfterPence, long leftAfterPence, boolean reversible, int people) { }
