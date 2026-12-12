package com.agenticsystemdesign.llmfundamentals.tokens;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.llmfundamentals.AgentProperties.KvProfile;
import com.agenticsystemdesign.llmfundamentals.gateway.Message;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest;
import com.agenticsystemdesign.llmfundamentals.sampling.Sampler;
import com.agenticsystemdesign.llmfundamentals.sampling.Sampler.Candidate;
import com.agenticsystemdesign.llmfundamentals.tokens.ContextBudget.ContextOverflowException;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/** Components 3 and 4: the context window, the KV cache, and the sampler. */
class TokensAndSamplingTest {

    private static final List<Candidate> CAPITAL = List.of(
            new Candidate(" Paris", 0.7), new Candidate(" the", 0.2), new Candidate(" a", 0.1));

    @Test
    void inputAndOutputShareTheWindow() {
        ModelRequest request = ModelRequest.of("r", "t", List.of(Message.user("x".repeat(3500))))
                .withMaxOutputTokens(1000);

        assertThat(ContextBudget.check(request, 2100, 3.5).fits()).as("1000 + 6 formatting + 1000 reply").isTrue();
        assertThat(ContextBudget.check(request, 2100, 2.0).fits()).as("a denser tokenizer: 1750 + 6 + 1000").isFalse();
        assertThatThrownBy(() -> ContextBudget.require(request, gatewayWithWindow(1500)))
                .isInstanceOf(ContextOverflowException.class).hasMessageContaining("1500-token");
    }

    private static com.agenticsystemdesign.llmfundamentals.gateway.ModelGateway gatewayWithWindow(int window) {
        return new com.agenticsystemdesign.llmfundamentals.gateway.DefaultModelGateway(
                new com.agenticsystemdesign.llmfundamentals.gateway.ScriptedModel(window),
                new com.agenticsystemdesign.llmfundamentals.budget.RunBudget(1, 1),
                new com.agenticsystemdesign.llmfundamentals.budget.PriceTable(Map.of()),
                new com.agenticsystemdesign.llmfundamentals.AgentProperties.Retry(1, java.time.Duration.ZERO,
                        java.time.Duration.ZERO), d -> { });
    }

    @Test
    void digitsEmojiAndCjkAreNotUndercounted() {
        // CodeRabbit: one characters-per-token ratio undercounts these. qwen3.5:4b's own counts (README):
        // one token per digit, ~2 per emoji.
        String digits = "2026-12-12 4111 1111 1111 1111 00042 1797073555209 3.14159265 ".repeat(5);
        assertThat(TokenEstimator.estimate(digits, 4.0)).as("qwen: 310 tokens").isGreaterThanOrEqualTo(310);
        assertThat(TokenEstimator.estimate("🎉👍🔥😂❤️🙏✨💯 ".repeat(20), 4.0)).as("qwen: 381").isGreaterThanOrEqualTo(381);
        assertThat(TokenEstimator.estimate("我想退货，因为花瓶到的时候已经碎了。可以退款吗？订单号是A1003。".repeat(4), 4.0))
                .as("qwen: 92").isGreaterThanOrEqualTo(92);
        assertThat(TokenEstimator.estimate("Items in the electronics, apparel and home categories can be returned "
                + "for a full refund within 45 days of delivery.", 4.0)).as("qwen: 24, and not wildly over")
                .isBetween(24, 40);
    }

    @Test
    void theEstimateErrsHighForBothTokenizersOnTheTextsMeasured() {
        // Token counts from each model's own tokenizer (README), net of count_tokens' ~8-token request wrapper.
        String facts = "Order A1003: category home, amount 89.99, ordered 2026-11-28, delivered 2026-12-05 "
                + "(7 days before today, 2026-12-12), final sale: yes.";
        assertThat(TokenEstimator.estimate(facts, 2.0)).as("Claude: 60 tokens").isGreaterThanOrEqualTo(60);
        String spanish = "El jarrón que compré en liquidación final llegó roto. ¿Me pueden reembolsar uno dañado?";
        assertThat(TokenEstimator.estimate(spanish, 3.5)).as("qwen3.5:4b: 25 tokens").isGreaterThanOrEqualTo(25);
    }

    @Test
    void reproducesTheLessonsKvCacheTableForQwen25_32B() {
        var kv = new KvCacheEstimator(Map.of("qwen2.5:32b", new KvProfile(64, 8, 128, 2, "hf")));

        var rows = kv.table(List.of(2048, 8192, 32768));

        assertThat(rows).extracting(r -> Math.round(r.megabytes())).containsExactly(537L, 2147L, 8590L);
    }

    @Test
    void aHybridModelKeepsAKvCacheOnlyForItsFullAttentionLayers() {
        // qwen3.5:4b: 8 of 32 layers are full attention, 4 KV heads of 256 dims, bf16.
        assertThat(KvCacheEstimator.bytesPerToken(new KvProfile(8, 4, 256, 2, "hf"))).isEqualTo(32_768);
    }

    @Test
    void temperatureZeroIsGreedy() {
        var greedy = Sampler.applyTemperature(CAPITAL, 0);

        assertThat(Sampler.tally(greedy, 100, new SplittableRandom(1))).containsEntry(" Paris", 100);
    }

    @Test
    void lowTemperatureSharpensAndHighTemperatureFlattens() {
        double cold = Sampler.applyTemperature(CAPITAL, 0.5).getFirst().probability();
        double hot = Sampler.applyTemperature(CAPITAL, 2.0).getFirst().probability();

        assertThat(cold).isGreaterThan(0.7);
        assertThat(hot).isLessThan(0.7);
        assertThat(Sampler.applyTemperature(CAPITAL, 1.0).getFirst().probability()).isCloseTo(0.7, within(1e-9));
    }

    @Test
    void samplingPicksTokensInProportionToTheirProbability() {
        var counts = Sampler.tally(CAPITAL, 10_000, new SplittableRandom(7));

        assertThat(counts.get(" Paris")).isBetween(6_800, 7_200);
        assertThat(counts.get(" a")).isBetween(900, 1_100);
    }

    @Test
    void aTinyTemperatureStillPicksTheFavourite() {
        // CodeRabbit: 0.6^10000 and 0.4^10000 both underflow to 0, and every draw fell through to the last token.
        var cold = Sampler.applyTemperature(List.of(new Candidate("a", 0.6), new Candidate("b", 0.4)), 0.0001);

        assertThat(cold.getFirst().token()).isEqualTo("a");
        assertThat(cold.getFirst().probability()).isCloseTo(1.0, within(1e-9));
    }

    @Test
    void tallyListsTheMostFrequentFirst() {
        var counts = Sampler.tally(List.of(new Candidate("a", 0.0), new Candidate("b", 1.0)), 5, new SplittableRandom(1));

        assertThat(counts.keySet()).containsExactly("b", "a");
    }

    @Test
    void topKAndTopPCutTheTail() {
        assertThat(Sampler.topK(CAPITAL, 2)).extracting(Candidate::token).containsExactly(" Paris", " the");
        assertThat(Sampler.topP(CAPITAL, 0.85)).extracting(Candidate::token).containsExactly(" Paris", " the");
        assertThat(Sampler.topP(CAPITAL, 0.5)).extracting(Candidate::token).containsExactly(" Paris");
    }
}
