package com.agenticsystemdesign.approvals;

/** What a person said. @param read the version of the order that was on their card */
public record Decision(boolean yes, int read, String reason) { }
