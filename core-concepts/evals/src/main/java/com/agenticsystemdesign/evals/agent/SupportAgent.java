package com.agenticsystemdesign.evals.agent;

import com.agenticsystemdesign.evals.shop.World;

/**
 * The system under test. It answers one customer message with the given version, using only the given world:
 * an eval trial's fixture world, the live shop, or a shadow world. It never knows which.
 */
public interface SupportAgent {

    AgentResult handle(SupportRequest request, World world, SystemVersion version);
}
