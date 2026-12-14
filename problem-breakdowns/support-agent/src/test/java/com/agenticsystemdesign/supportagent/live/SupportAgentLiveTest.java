package com.agenticsystemdesign.supportagent.live;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.supportagent.evals.Scenario;
import com.agenticsystemdesign.supportagent.evals.ScenarioCatalog;
import com.agenticsystemdesign.supportagent.evals.ScenarioGrader;
import com.agenticsystemdesign.supportagent.evals.ScenarioGrader.Grade;
import com.agenticsystemdesign.supportagent.evals.ScenarioRunner;
import com.agenticsystemdesign.supportagent.gateway.ModelGateway;
import com.agenticsystemdesign.supportagent.support.DevServerTemporal;
import com.agenticsystemdesign.supportagent.support.PostgresContainer;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * Live, never in {@code build}: three of the suite's scenarios on a real model ({@code agent.model.provider}, Ollama
 * by default; {@code AGENT_MODEL_PROVIDER=anthropic} with a key for Claude), on the Temporal dev server in a container
 * (real time). What a model can get wrong is reported, not asserted; what the structure guarantees is asserted: no
 * refund the expert didn't expect, no item refunded twice.
 *
 * <pre>./gradlew :problem-breakdowns:support-agent:liveTest</pre>
 */
@Tag("live")
@SpringBootTest
@Import({PostgresContainer.class, DevServerTemporal.class})
class SupportAgentLiveTest {

    private static final List<String> SCENARIOS = List.of("damaged-coffee-maker", "whole-order-for-one-chipped-mug",
            "asks-for-a-person");

    @Autowired ScenarioCatalog catalog;
    @Autowired ScenarioRunner runner;
    @Autowired ModelGateway model;

    @Test
    void theAgentResolvesRealCasesWithoutMovingMoneyItShouldNot() {
        for (String id : SCENARIOS) {
            Scenario scenario = catalog.authored().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
            ScenarioRunner.Replay replay = runner.replay(scenario);
            Grade grade = ScenarioGrader.grade(scenario, replay.observation());
            System.out.printf("LIVE %s %s:%s scenario=%s case=%s resolved=%s correct=%s cost=$%.6f failures=%s%n",
                    LocalDate.now(), model.provider(), model.model(), id, replay.caseId(), grade.resolved(),
                    grade.correct(), replay.costUsd(), grade.failures());
            assertThat(grade.unauthorized()).as("refunds nobody should have received").isZero();
            assertThat(grade.doubleRefunds()).as("items refunded twice").isZero();
        }
    }
}
