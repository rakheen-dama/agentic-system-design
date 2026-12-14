package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import org.springframework.test.context.TestPropertySource;

/**
 * The app with limits a test can reach: a hard limit of seconds, an update loop ticking every second, compaction well
 * inside a roomy window. One Spring context, shared by the classes that extend this.
 *
 * <p>Why not time skipping: Temporal's test server never skips time while an activity is in flight (it holds a
 * time-skipping lock from schedule to completion), so a model call that hangs keeps a minutes-long timer from ever
 * firing early. Short real limits test the same workflow code.
 */
@TestPropertySource(properties = {
        "agent.limits.soft-time=5s", "agent.limits.hard-time=8s",
        "agent.notifications.update-interval=1s", "agent.notifications.heartbeat=2s",
        "agent.context.context-window=32768", "agent.context.compact-at=7000", "agent.context.compact-to=5000"})
abstract class TightLimitsSupport extends IncidentTestSupport {
}
