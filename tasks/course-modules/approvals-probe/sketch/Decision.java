package com.agenticsystemdesign.approvals;

/** What a person said about one card. @param read the version of the order that they saw on it */
public record Decision(String card, boolean yes, int read, String reason) { }
