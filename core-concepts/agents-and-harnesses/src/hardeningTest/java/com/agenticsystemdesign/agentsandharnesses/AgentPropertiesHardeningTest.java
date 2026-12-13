package com.agenticsystemdesign.agentsandharnesses;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/** Hardening, not the lesson: the limits a run is given, as intake and the task suite freeze them. */
class AgentPropertiesHardeningTest {

    private static AgentProperties properties(String provider) {
        return new AgentProperties(null, new AgentProperties.ModelSettings(provider, "m", 8192, false), null,
                new AgentProperties.Anthropic("claude", 200_000, 0.10, 1.0), 0.50, null, null, null, null,
                new AgentProperties.Limits(20, Duration.ofMinutes(3), Duration.ofMinutes(4), 3, 5, 3, 1024), null,
                new AgentProperties.Tools(4), null, null, null,
                new AgentProperties.Approval(Duration.ofDays(7), "shop/fixes"),
                new AgentProperties.People(List.of("ana"), List.of("tom"), "suite-bot"),
                new AgentProperties.Subagent(6, 0.3, 1200), null);
    }

    @Test
    void aClaudeRunIsFrozenWithTheLowerOfTheTwoCaps() {
        // Intake and the suite both freeze runLimits() into the TaskSpec: the budget the workflow enforces.
        assertThat(properties("anthropic").runLimits().budgetUsd()).isEqualTo(0.10);
        assertThat(properties("ollama").runLimits().budgetUsd()).isEqualTo(0.50);
    }

    @Test
    void zeroParallelReadsIsRefusedAtStartup() {
        var config = new MapConfigurationPropertySource(Map.of("agent.tools.max-parallel", "0"));

        assertThatThrownBy(() -> new Binder(config).bind("agent.tools", AgentProperties.Tools.class))
                .isInstanceOf(BindException.class)
                .hasRootCauseMessage("agent.tools.max-parallel must be at least 1, not 0");
    }
}
