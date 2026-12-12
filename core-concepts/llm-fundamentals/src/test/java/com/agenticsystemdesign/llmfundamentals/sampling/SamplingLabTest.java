package com.agenticsystemdesign.llmfundamentals.sampling;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.llmfundamentals.AgentProperties.Price;
import com.agenticsystemdesign.llmfundamentals.AgentProperties.Retry;
import com.agenticsystemdesign.llmfundamentals.budget.PriceTable;
import com.agenticsystemdesign.llmfundamentals.budget.RunBudget;
import com.agenticsystemdesign.llmfundamentals.gateway.DefaultModelGateway;
import com.agenticsystemdesign.llmfundamentals.gateway.ScriptedModel;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SamplingLabTest {

    private final ScriptedModel model = new ScriptedModel(8192);
    private final SamplingLab lab = new SamplingLab(new DefaultModelGateway(model, new RunBudget(1.0, 8),
            new PriceTable(Map.of("scripted", Price.ZERO)), new Retry(1, Duration.ZERO, Duration.ZERO), d -> { }));

    @Test
    void topMustAskForAtLeastOneAlternative() {
        // CodeRabbit: top=0 left an empty distribution and the first draw threw NoSuchElementException.
        assertThatThrownBy(() -> lab.nextToken("r", "The capital of France is", 0, List.of(1.0), 10))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("between 1 and 20");
        assertThatThrownBy(() -> lab.nextToken("r", "x", 21, List.of(1.0), 10))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
