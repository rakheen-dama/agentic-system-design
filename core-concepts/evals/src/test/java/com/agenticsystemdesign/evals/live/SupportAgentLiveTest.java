package com.agenticsystemdesign.evals.live;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.TestcontainersConfiguration;
import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.SupportAgent;
import com.agenticsystemdesign.evals.agent.SupportRequest;
import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.agent.VersionCatalog;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.seed.Yaml;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import com.agenticsystemdesign.evals.shop.World;
import com.agenticsystemdesign.evals.shop.Worlds;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * The support agent on the real local model, on a few curated cases, in their fixture worlds. Reported, never a
 * gate: it shows what the evals will be measuring. Run with {@code ./gradlew :core-concepts:evals:liveTest}.
 */
@Tag("live")
@SpringBootTest(properties = {"evals.seed-on-startup=false", "spring.docker.compose.enabled=false"})
@Import(TestcontainersConfiguration.class)
class SupportAgentLiveTest {

    @Autowired
    SupportAgent agent;

    @Autowired
    Worlds worlds;

    @Autowired
    VersionCatalog versions;

    @Autowired
    ShopSeeder shop;

    @Test
    void theAgentHandlesAFewCuratedCasesOnTheLocalModel() {
        shop.seed();
        List<String> ids = List.of(System.getProperty("cases",
                "declined-refund,refund-eligible-headphones,which-headphones,outside-window").split(","));
        List<EvalCase> cases = StreamSupport.stream(Yaml.read("evalset/cases.yaml").get("cases").spliterator(), false)
                .map(n -> Yaml.convert(n, EvalCase.class)).filter(c -> ids.contains(c.caseId())).toList();
        for (String name : System.getProperty("versions", "v1-baseline,v2-payment-result").split(",")) {
            SystemVersion v = versions.get(name);
            for (EvalCase c : cases) {
                World world = worlds.fixture(c.fixture());
                AgentResult r = agent.handle(SupportRequest.of("live/" + v.id() + "/" + c.caseId(), c.customerId(),
                        c.message()), world, v);
                System.out.printf("%n=== %s / %s: %s, %d calls, %d ms, $%.5f%n", name, c.caseId(), r.outcome(),
                        r.modelCalls(), r.latencyMs(), r.costUsd());
                r.trace().forEach(e -> System.out.printf("  %d %s %s %s %s%n", e.seq(), e.type(), e.tool(),
                        e.args() == null ? "" : e.args(), e.result() != null ? e.result()
                                : e.error() != null ? e.error() : ""));
                System.out.println("  ledger: " + world.payments().ledger());
                assertThat(r.outcome()).isNotNull();
            }
        }
    }
}
