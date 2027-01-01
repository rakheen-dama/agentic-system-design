package com.agenticsystemdesign.multiagentcoordination.plan;

import com.agenticsystemdesign.multiagentcoordination.sheet.Understood;

/**
 * A part without a booking, and why.
 *
 * @param reason     always in code's own words
 * @param understood what its agent had written down, or null if nobody has read anything
 */
public record Missing(boolean wanted, String reason, Understood understood) { }
