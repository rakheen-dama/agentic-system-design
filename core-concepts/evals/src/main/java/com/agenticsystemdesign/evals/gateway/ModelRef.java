package com.agenticsystemdesign.evals.gateway;

/**
 * Which model a call goes to: the agent of one system version, or the judge. A version under evaluation and the
 * judge grading it are different models, so the module needs more than one gateway.
 *
 * @param provider scripted, ollama or anthropic
 * @param model    the provider's model name, e.g. {@code qwen3.5:4b}, {@code gemma4:e2b-it-q4_K_M}
 */
public record ModelRef(String provider, String model) {

    @Override
    public String toString() {
        return provider + ":" + model;
    }
}
