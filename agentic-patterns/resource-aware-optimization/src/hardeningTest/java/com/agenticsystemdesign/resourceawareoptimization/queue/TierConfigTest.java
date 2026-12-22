package com.agenticsystemdesign.resourceawareoptimization.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.agenticsystemdesign.resourceawareoptimization.ResourceAwareOptimizationApplication;
import com.agenticsystemdesign.resourceawareoptimization.orders.Order;
import com.agenticsystemdesign.resourceawareoptimization.read.Attempt;
import com.agenticsystemdesign.resourceawareoptimization.read.OrderReader;
import com.agenticsystemdesign.resourceawareoptimization.read.Tier;
import com.agenticsystemdesign.resourceawareoptimization.run.Run;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

/** Nobody spends real money by accident, and whoever means to finds out at startup what is missing. */
class TierConfigTest {

    private final WebApplicationContextRunner app = new WebApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(ResourceAwareOptimizationApplication.class)
            .withPropertyValues("agent.model.provider=scripted", "agent.tiers.haiku.api-key=");

    @Test
    void claudeIsOffUntilItIsAskedForAndThenItNeedsAKey() {
        app.withPropertyValues("agent.tiers.haiku.enabled=false").run(context -> assertThatIllegalArgumentException()
                .isThrownBy(() -> context.getBean(Tiers.class).of(Policy.CASCADE_HAIKU))
                .withMessageContaining("HAIKU_TIER=true"));

        app.withPropertyValues("agent.tiers.haiku.enabled=true").run(context -> assertThat(context).getFailure()
                .rootCause().hasMessageContaining("ANTHROPIC_API_KEY"));

        app.withPropertyValues("agent.tiers.haiku.enabled=true", "agent.tiers.haiku.api-key=not-a-real-key")
                .run(context -> {
                    List<Tier> tiers = context.getBean(Tiers.class).of(Policy.CASCADE_HAIKU);
                    assertThat(tiers).extracting(Tier::id).containsExactly(Tier.Id.FAST, Tier.Id.HAIKU);
                    assertThat(tiers.getLast().gateway()).isNotSameAs(tiers.getFirst().gateway());
                    assertThat(tiers.getLast().temperature()).isNull();
                    assertThat(Policy.CASCADE_HAIKU.dollars()).isEqualTo("shadow + billed");
                    assertThat(Policy.CASCADE.dollars()).as("two tiers, one kind").isEqualTo("shadow");
                    assertThat(context.getBean(TierConfig.TierSettings.class).toString())
                            .doesNotContain("not-a-real-key");
                });
    }

    /** Refused before it is sent, so no network either: at $10 per million, 5,000 tokens don't fit $0.008. */
    @Test
    void claudeIsReservedAtItsOwnPrice() {
        app.withPropertyValues("agent.tiers.haiku.enabled=true", "agent.tiers.haiku.api-key=not-a-real-key",
                "agent.tiers.haiku.price.output=10").run(context -> {
                    Tier haiku = context.getBean(Tiers.class).of(Policy.CASCADE_HAIKU).getLast();
                    Attempt attempt = new OrderReader().read(new Run("run", 0.008, 48), haiku,
                            new Order("Q", "shop", "Two gel pens.", 2, 2_40));
                    assertThat(attempt.outcome()).isEqualTo(Attempt.Outcome.NOT_SENT);
                    assertThat(attempt.reason()).endsWith("(shadow and billed dollars together)");
                });
    }

    @Test
    void theLocalTiersAreTheLocalModelWithThinkingOffAndOn() {
        app.withPropertyValues("agent.tiers.haiku.enabled=false").run(context -> {
            List<Tier> tiers = context.getBean(Tiers.class).of(Policy.CASCADE);
            assertThat(tiers).extracting(Tier::think).containsExactly(false, true);
            assertThat(tiers).extracting(Tier::maxOutputTokens).containsExactly(300, 5000);
            assertThat(tiers).extracting(Tier::temperature).containsOnly(0.0);
            assertThat(tiers.getFirst().gateway()).isSameAs(tiers.getLast().gateway());
        });
    }
}
