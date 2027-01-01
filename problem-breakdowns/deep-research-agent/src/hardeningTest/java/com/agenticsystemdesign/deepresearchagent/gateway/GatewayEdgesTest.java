package com.agenticsystemdesign.deepresearchagent.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.deepresearchagent.run.LimitException;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** Ways around the budget that the lesson's tests don't show. */
class GatewayEdgesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Price PRICE = new Price(0.10, 0.50, 0.01);
    private static final ModelRequest REQUEST = request(100);
    private static final double WORST_CASE = PRICE.worstCase(TokenEstimator.estimate(REQUEST), 100);

    private final Run run = new Run("edge", 1.00, 8);

    @Test
    void aCallThatEndsInABugOrWithoutTokenCountsIsPaidForInFull() {
        ScriptedModel broken = new ScriptedModel().enqueue(request -> {
            throw new IllegalStateException("a bug in an adapter");
        });
        assertThatIllegalStateException().isThrownBy(() -> gateway(broken).complete(run, REQUEST));
        assertThat(run.totals()).isEqualTo(new Run.Totals(1, WORST_CASE, 0, 1.00, 8));
        assertThat(run.trace()).singleElement()
                .satisfies(event -> assertThat(event.data()).containsEntry("outcome", "ERROR")
                        .as("the exam adds up its seconds").containsKey("latencyMs"));

        ModelAdapter silent = new ScriptedModel() {
            @Override
            public ModelResponse complete(ModelRequest request) {
                return reply("Hi"); // the bare reply says nothing about its input
            }
        };
        assertThat(gateway(silent).complete(run, REQUEST).costUsd()).isEqualTo(WORST_CASE);
    }

    /** A provider that reports more cached tokens than input would otherwise be paid less than nothing. */
    @Test
    void moreCachedTokensThanInputNeverLowerWhatARunHasSpent() {
        ModelAdapter confused = new ScriptedModel() {
            @Override
            public ModelResponse complete(ModelRequest request) {
                return new ModelResponse("scripted", "Hi", List.of(), ModelResponse.FinishReason.STOP,
                        new ModelResponse.Usage(10, 1, 100_000), 0, -1, 0);
            }
        };

        ModelResponse reply = gateway(confused).complete(run, REQUEST);

        assertThat(reply.usage().cachedInputTokens()).isEqualTo(10);
        assertThat(reply.costUsd()).isEqualTo(PRICE.cost(new ModelResponse.Usage(10, 1, 10))).isPositive();
        assertThat(run.totals().costUsd()).isEqualTo(reply.costUsd());
    }

    @Test
    void aReplyLimitOfAnySizeIsCheckedAgainstTheWindow() {
        assertThatThrownBy(() -> gateway(new ScriptedModel()).complete(run, request(Integer.MAX_VALUE)))
                .isInstanceOfSatisfying(LimitException.class,
                        e -> assertThat(e.limit()).isEqualTo(LimitException.Limit.CONTEXT));
    }

    @Test
    void aReservationCoversAPromptServedFromACacheThatCostsMore() {
        Price dearCache = new Price(1, 1, 2);

        assertThat(dearCache.worstCase(100, 10))
                .isGreaterThanOrEqualTo(dearCache.cost(new ModelResponse.Usage(100, 10, 100)));
    }

    /** The estimate can be wrong. Then one call can end over the budget, but it is charged in full and is the last. */
    @Test
    void aCallThatReadMoreThanEstimatedIsChargedInFullAndNothingIsSentAfterIt() {
        ScriptedModel readsMore = new ScriptedModel() {
            @Override
            public ModelResponse complete(ModelRequest request) {
                ModelResponse reply = super.complete(request);
                return new ModelResponse("scripted", "Hi", List.of(), reply.finishReason(),
                        new ModelResponse.Usage(10_000, 100, 0), 0, -1, 0);
            }
        };
        Run tight = new Run("tight", WORST_CASE, 8);

        double costUsd = gateway(readsMore).complete(tight, REQUEST).costUsd();

        assertThat(costUsd).isEqualTo(PRICE.worstCase(10_000, 100)).isGreaterThan(WORST_CASE);
        assertThat(tight.totals()).isEqualTo(new Run.Totals(1, costUsd, 0, WORST_CASE, 8));
        assertThatThrownBy(() -> gateway(readsMore).complete(tight, REQUEST)).isInstanceOf(LimitException.class);
        assertThat(readsMore.received()).hasSize(1);
    }

    /** The chat template adds far more than we send once there are tools. Recorded: qwen3.5:4b, 2026-12-20. */
    @Test
    void theEstimateCoversWhatTheChatTemplateAddsForTools() {
        ToolDefinition tool = new ToolDefinition("cancel_booking", "Cancels one booking.", JSON.readTree("""
                {"type": "object", "properties": {
                   "booking_id": {"type": "string", "description": "The booking's reference"},
                   "reason": {"type": "string", "enum": ["ILLNESS", "TRAVEL", "OTHER"]},
                   "notify": {"type": "boolean"}},
                 "required": ["booking_id", "reason"]}"""));
        ModelRequest recorded = new ModelRequest("test",
                List.of(Message.user("I can't make Thursday, please cancel it.")), List.of(tool), 1, null);

        assertThat(TokenEstimator.estimate(recorded)).as("the model read 326 tokens").isBetween(326, 2 * 326);
    }

    @Test
    void theAppRefusesToStartWithoutAPriceOrWithAProviderItDoesNotHave() {
        ApplicationContextRunner app = new ApplicationContextRunner().withUserConfiguration(GatewayConfig.class)
                .withBean(RestClient.Builder.class, RestClient::builder).withBean(JsonMapper.class, () -> JSON)
                .withPropertyValues("agent.model.provider=scripted", "agent.model.context-window=1000", "agent.model.wide-window=3000",
                        "agent.model.price.input=0.10", "agent.model.price.output=0.50",
                        "agent.model.price.cache-read=0.01", "agent.budget-usd=0.02", "agent.max-steps=8");

        app.run(context -> assertThat(context).hasBean("gateway").hasBean("wideGateway"));
        app.withPropertyValues("agent.model.price.output=0").run(context -> assertThat(context).getFailure()
                .rootCause().hasMessageContaining("every price must be a finite number above 0"));
        app.withPropertyValues("agent.model.provider=openai").run(context -> assertThat(context).getFailure()
                .rootCause().hasMessageContaining("scripted, ollama and anthropic only"));
        app.withPropertyValues("agent.model.provider=anthropic", "agent.anthropic.api-key= ").run(context ->
                assertThat(context).getFailure().rootCause().hasMessageContaining("needs a key in ANTHROPIC_API_KEY"));
    }

    /** One name and two limits are easily mixed up: each setting goes to its own model, and each gateway has its own window. */
    @Test
    void eachProviderGetsItsOwnNameAndTheLimitForAWholeReplyAndEachGatewayItsWindow() throws IOException {
        ModelRequest long16K = new ModelRequest("test", List.of(Message.user("word ".repeat(8_000))), 100, null);
        for (String[] provider : new String[][] {{"ollama", "qwen3.5:4b"}, {"anthropic", "claude-haiku-5-5"}}) {
            try (SlowServer slow = new SlowServer()) {
                new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                        .withUserConfiguration(GatewayConfig.class).withBean(RestClient.Builder.class, RestClient::builder)
                        .withBean(JsonMapper.class, () -> JSON).withPropertyValues("agent.model.provider=" + provider[0],
                                "agent.model.name=qwen3.5:4b", "agent.anthropic.api-key=FAKE-key-for-a-test",
                                "agent.anthropic.base-url=" + slow.url(), "agent.ollama.base-url=" + slow.url(),
                                "agent.connect-timeout=60s", "agent.response-timeout=400ms", "agent.retry.max-attempts=1")
                        .run(context -> {
                            assertThat(context.getBean(GatewayConfig.Models.class).apply(8_192).model()).isEqualTo(provider[1]);
                            assertThatThrownBy(() -> context.getBean("gateway", ModelGateway.class).complete(run, long16K))
                                    .as("too long for the reader").isInstanceOf(LimitException.class);
                            long start = System.nanoTime();
                            assertThatThrownBy(() -> context.getBean("wideGateway", ModelGateway.class).complete(run, long16K))
                                    .as("and sent from here").isInstanceOf(ModelException.class);
                            assertThat(Duration.ofNanos(System.nanoTime() - start)).as(provider[0]).isLessThan(Duration.ofSeconds(5));
                        });
            }
        }
    }

    /** Half of each wait is left to chance. */
    @Test
    void theWaitsGetLongerUpToALimit() {
        Retry retry = new Retry(5, Duration.ofMillis(100), Duration.ofMillis(300));
        long[] longest = {100, 200, 300, 300};
        for (int attempt = 1; attempt <= longest.length; attempt++) {
            for (int i = 0; i < 200; i++) {
                assertThat(retry.delayAfter(attempt).toMillis()).isBetween(longest[attempt - 1] / 2, longest[attempt - 1]);
            }
        }
    }

    /** Found while retrying, a bad setting would hide the outage that the retry was for. */
    @Test
    void aRetrySettingThatCannotWorkIsRefusedBeforeTheFirstCall() {
        Duration ok = Duration.ofMillis(1);
        Duration negative = Duration.ofMillis(-2);

        assertThatIllegalArgumentException().isThrownBy(() -> new Retry(0, ok, ok));
        assertThatIllegalArgumentException().isThrownBy(() -> new Retry(3, negative, ok));
        assertThatIllegalArgumentException().isThrownBy(() -> new Retry(3, ok, negative));
        assertThatIllegalArgumentException().isThrownBy(() -> new Retry(3, null, ok));
        assertThatIllegalArgumentException().isThrownBy(() -> new Retry(3, ok, null));
        assertThat(new Retry(1, Duration.ZERO, Duration.ZERO).delayAfter(1)).as("no wait is fine").isZero();
    }

    private static ModelGateway gateway(ModelAdapter adapter) {
        return new ModelGateway(adapter, PRICE, 1_000, new Retry(3, Duration.ofMillis(1), Duration.ofMillis(2)));
    }

    private static ModelRequest request(int maxOutputTokens) {
        return new ModelRequest("test", List.of(Message.user("Say hello.")), maxOutputTokens, null);
    }
}
