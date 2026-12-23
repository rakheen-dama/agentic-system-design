package com.agenticsystemdesign.codereviewbot.gateway;

/**
 * The two halves of a review's money. The investigation can't spend what checking its findings will need: the split is
 * two rows in {@code budgets}, not a rule the reviewer is asked to follow.
 */
public enum Pot { REVIEW, VERIFICATION }
