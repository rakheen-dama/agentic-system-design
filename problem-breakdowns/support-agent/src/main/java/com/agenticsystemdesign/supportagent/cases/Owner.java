package com.agenticsystemdesign.supportagent.cases;

/**
 * Who handles a case now. The case workflow holds it and is the only one that changes it; {@code cases.owner} is its
 * projection. AI: the agent replies and acts. QUEUED: waiting for a person; the agent may still answer, read-only.
 * REP: a person owns it; no AI turn starts and no AI action is submitted.
 */
public enum Owner { AI, QUEUED, REP }
