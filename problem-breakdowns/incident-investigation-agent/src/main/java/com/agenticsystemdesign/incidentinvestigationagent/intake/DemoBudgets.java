package com.agenticsystemdesign.incidentinvestigationagent.intake;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * A smaller budget cap for one demo alert (the demo shows the hard limit), set by the loopback demo endpoint before
 * the alert is posted and read when intake opens its investigation. The public webhook can't set one. In memory:
 * a demo knob, not a product feature.
 */
@Component
class DemoBudgets {

    private final Map<String, BigDecimal> capByAlert = new ConcurrentHashMap<>();

    void set(String alertId, BigDecimal capUsd) {
        capByAlert.put(alertId, capUsd);
    }

    Optional<BigDecimal> capFor(String alertId) {
        return Optional.ofNullable(capByAlert.get(alertId));
    }
}
