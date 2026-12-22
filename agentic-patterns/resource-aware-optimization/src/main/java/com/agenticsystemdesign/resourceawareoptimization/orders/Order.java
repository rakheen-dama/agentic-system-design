package com.agenticsystemdesign.resourceawareoptimization.orders;

/**
 * One order form: a note in the shop's own words, and the two control totals the shop typed beside it. The right
 * reading isn't here, so no run can see it: {@code Answers} keeps it, for the report only.
 */
public record Order(String id, String shop, String note, int formUnits, int formPence) { }
