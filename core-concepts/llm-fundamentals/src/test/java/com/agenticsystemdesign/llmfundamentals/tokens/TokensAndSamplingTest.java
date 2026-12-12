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

        assertThat(ContextBudget.check(request, 2100).fits()).as("1000 + 6 formatting + 1000 reply").isTrue();
        assertThatThrownBy(() -> ContextBudget.require(request, 1500))
                .isInstanceOf(ContextOverflowException.class).hasMessageContaining("1500-token");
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
    void topKAndTopPCutTheTail() {
        assertThat(Sampler.topK(CAPITAL, 2)).extracting(Candidate::token).containsExactly(" Paris", " the");
        assertThat(Sampler.topP(CAPITAL, 0.85)).extracting(Candidate::token).containsExactly(" Paris", " the");
        assertThat(Sampler.topP(CAPITAL, 0.5)).extracting(Candidate::token).containsExactly(" Paris");
    }
}
