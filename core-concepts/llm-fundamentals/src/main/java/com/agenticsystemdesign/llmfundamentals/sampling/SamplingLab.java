package com.agenticsystemdesign.llmfundamentals.sampling;

import com.agenticsystemdesign.llmfundamentals.gateway.Message;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelGateway;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest.Sampling;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse.TokenLogprob;
import com.agenticsystemdesign.llmfundamentals.sampling.Sampler.Candidate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * Next-token prediction made visible. One forward pass gives a probability for every token; we ask the model
 * for its top alternatives at the first position, then run our own {@link Sampler} over them at several
 * temperatures. A second experiment repeats the same prompt to show what actually comes back, and that
 * temperature 0 is not a promise of identical output.
 */
public class SamplingLab {

    private static final String SYSTEM = "Continue the user's text with the next few words. No preamble.";

    private final ModelGateway gateway;

    public SamplingLab(ModelGateway gateway) {
        this.gateway = gateway;
    }

    public NextToken nextToken(String runId, String text, int top, List<Double> temperatures, int draws) {
        if (top < 1 || top > 20) {
            throw new IllegalArgumentException("top must be between 1 and 20 (Ollama's limit), not " + top);
        }
        ModelResponse r = gateway.complete(ModelRequest.of(runId, "next-token",
                        List.of(Message.system(SYSTEM), Message.user(text)))
                .withMaxOutputTokens(1).withSampling(Sampling.greedy()).withTopLogprobs(top));
        if (r.logprobs().isEmpty()) {
            throw new IllegalStateException(r.provider() + " does not report logprobs");
        }
        TokenLogprob first = r.logprobs().getFirst();
        List<Candidate> dist = first.top().stream().map(t -> new Candidate(t.token(), t.probability())).toList();
        double shown = dist.stream().mapToDouble(Candidate::probability).sum();

        Map<String, Map<String, Integer>> byTemperature = new LinkedHashMap<>();
        for (double t : temperatures) {
            // Seeded, so the demo prints the same counts every time.
            byTemperature.put("T=" + t, Sampler.tally(Sampler.applyTemperature(Sampler.normalise(dist), t), draws,
                    new SplittableRandom(42)));
        }
        return new NextToken(text, r.model(), dist, 1 - shown, byTemperature);
    }

    public Repeats repeat(String runId, String text, int n, double temperature, int maxTokens) {
        Map<String, Integer> outputs = new LinkedHashMap<>();
        List<Double> firstTokenLogprob = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            ModelResponse r = gateway.complete(ModelRequest.of(runId, "repeat",
                            List.of(Message.system(SYSTEM), Message.user(text)))
                    .withMaxOutputTokens(maxTokens).withSampling(Sampling.temperature(temperature)).withTopLogprobs(1));
            outputs.merge(r.content(), 1, Integer::sum);
            if (!r.logprobs().isEmpty()) {
                firstTokenLogprob.add(r.logprobs().getFirst().logprob());
            }
        }
        return new Repeats(text, temperature, n, outputs, firstTokenLogprob);
    }

    /**
     * @param distribution    the model's top tokens and their probabilities
     * @param otherMass       probability left for every token not shown
     * @param drawsPerTemperature how often each token came out of our sampler at each temperature
     */
    public record NextToken(String text, String model, List<Candidate> distribution, double otherMass,
                            Map<String, Map<String, Integer>> drawsPerTemperature) { }

    /** Distinct outputs and their counts; the first token's log probability per run shows drift at T=0. */
    public record Repeats(String text, double temperature, int runs, Map<String, Integer> outputs,
                          List<Double> firstTokenLogprob) { }
}
