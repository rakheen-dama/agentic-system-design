package com.agenticsystemdesign.evals.evalset;

/**
 * TUNING cases may be read, failure by failure, while improving the agent. HELD_OUT cases are only ever reported
 * in aggregate; reading one's details moves it to TUNING for good (it has now guided a change).
 */
public enum Split { TUNING, HELD_OUT }
