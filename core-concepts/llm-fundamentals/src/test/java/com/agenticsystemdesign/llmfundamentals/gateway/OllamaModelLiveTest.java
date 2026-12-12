package com.agenticsystemdesign.llmfundamentals.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse.FinishReason;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** Against a real Ollama (OLLAMA_BASE_URL, OLLAMA_MODEL). Never runs in CI: {@code ./gradlew liveTest}. */
@Tag("live")
class OllamaModelLiveTest {

    private final OllamaModel model = new OllamaModel(RestClient.builder(), JsonMapper.builder().build(),
            System.getenv().getOrDefault("OLLAMA_BASE_URL", "http://localhost:11434"),
            System.getenv().getOrDefault("OLLAMA_MODEL", "qwen3.5:4b"), 8192,
            Duration.ofSeconds(5), Duration.ofSeconds(120), Duration.ofMinutes(10));

    @Test
    void reportsTokensAndTimingsWithThinkingOff() {
        ModelResponse r = model.complete(ModelRequest.of("live", "probe",
                        List.of(Message.user("What is the capital of France? One word."))).withMaxOutputTokens(20),
                ModelAdapter.StreamListener.NONE);
        print(r);

        assertThat(r.content()).containsIgnoringCase("paris");
        assertThat(r.reasoning()).isEmpty();
        assertThat(r.usage().inputTokens()).isPositive();
        assertThat(r.timings().prefillMs()).isNotNegative();
    }

    @Test
    void countsReasoningTokensApartFromTheAnswer() {
        ModelResponse r = model.complete(ModelRequest.of("live", "probe",
                        List.of(Message.user("What is 17 * 23? Answer with the number only.")))
                        .withThink(true).withMaxOutputTokens(2000),
                ModelAdapter.StreamListener.NONE);
        print(r);

        assertThat(r.content()).contains("391");
        assertThat(r.reasoning()).isNotBlank();
        assertThat(r.usage().reasoningTokens()).isPositive().isLessThan(r.usage().outputTokens());
        assertThat(r.timings().firstContentMs()).isGreaterThan(r.timings().firstTokenMs());
    }

    @Test
    void reasoningCanUseTheWholeLengthLimit() {
        ModelResponse r = model.complete(ModelRequest.of("live", "probe",
                        List.of(Message.user("Prove that there are infinitely many primes, carefully.")))
                        .withThink(true).withMaxOutputTokens(60),
                ModelAdapter.StreamListener.NONE);
        print(r);

        assertThat(r.finishReason()).isEqualTo(FinishReason.REASONING_TRUNCATED);
    }

    @Test
    void countsTokensWithTheModelsOwnTokenizer() {
        int n = model.countTokens("The cat did something.");
        System.out.println("tokens=" + n);
        assertThat(n).isBetween(4, 8);
    }

    private static void print(ModelResponse r) {
        System.out.printf("content=%s%nusage=%s%ntimings=%s%nfinish=%s reasoningChars=%d%n",
                r.content(), r.usage(), r.timings(), r.finishReason(), r.reasoning().length());
    }
}
