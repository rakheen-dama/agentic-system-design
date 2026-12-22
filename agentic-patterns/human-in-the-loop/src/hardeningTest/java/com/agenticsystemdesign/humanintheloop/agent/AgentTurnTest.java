package com.agenticsystemdesign.humanintheloop.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.agenticsystemdesign.humanintheloop.action.Order;
import com.agenticsystemdesign.humanintheloop.box.DeskRecords;
import com.agenticsystemdesign.humanintheloop.desk.DeskRequest;
import com.agenticsystemdesign.humanintheloop.gateway.AgentProperties;
import com.agenticsystemdesign.humanintheloop.gateway.ModelGateway;
import com.agenticsystemdesign.humanintheloop.gateway.Price;
import com.agenticsystemdesign.humanintheloop.gateway.Retry;
import com.agenticsystemdesign.humanintheloop.gateway.ScriptedModel;
import com.agenticsystemdesign.humanintheloop.run.Run;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

class AgentTurnTest {

    private final DeskRecords records = mock(DeskRecords.class);

    /** Six turns with a sixth each: whatever happens to one of them, the run can't pass its caps. */
    @Test
    void aTurnGetsASixthOfTheRunsCaps() {
        turn(0.06, 12).next(new DeskRequest("r", new Order("BW-3107", "Imogen Hale", 6, "GO-16A", 192_00, 0, 1), "Hi", 1),
                1, List.of());

        ArgumentCaptor<Run> run = ArgumentCaptor.forClass(Run.class);
        verify(records).used(run.capture(), eq(1));
        assertThat(run.getValue().totals().budgetUsd()).isEqualTo(0.01);
        assertThat(run.getValue().totals().maxSteps()).isEqualTo(2);
        assertThatThrownBy(() -> turn(0.06, 5)).hasMessageContaining("at least 6");
    }

    private AgentTurn turn(double budgetUsd, int maxSteps) {
        Retry retry = new Retry(1, Duration.ZERO, Duration.ZERO);
        ModelGateway gateway = new ModelGateway(new ScriptedModel(), new Price(0.1, 0.5, 0.01), 8192, retry);
        return new AgentTurn(gateway, records, JsonMapper.builder().build(),
                new AgentProperties(null, null, budgetUsd, maxSteps, null, null, retry));
    }
}
