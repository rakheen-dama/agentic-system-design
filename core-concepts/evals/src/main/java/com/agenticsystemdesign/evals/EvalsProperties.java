package com.agenticsystemdesign.evals;

import java.time.Duration;
import java.time.LocalDate;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code evals.*} settings in application.yaml. */
@ConfigurationProperties("evals")
public record EvalsProperties(boolean seedOnStartup, Shop shop, Agent agent, Judge judge, Run run, Online online) {

    /** @param today the shop's date for live conversations; fixed so the demo reads the same every day */
    public record Shop(LocalDate today) { }

    /**
     * The support agent's own limits (the system under test).
     *
     * @param maxTurns        model turns per conversation before it stops with STEP_LIMIT
     * @param repairLimit     malformed tool calls in a row before it gives up
     * @param maxOutputTokens per model call
     */
    public record Agent(int maxTurns, int repairLimit, int maxOutputTokens) { }

    /**
     * The LLM judge, from another model family than the agent (self-preference: README, "LLM judge").
     *
     * @param rubric      the rubric resource under {@code rubrics/}, e.g. {@code v2-evidence}
     * @param votes       independent gradings per check; the majority decides and a split is flagged
     */
    public record Judge(String provider, String model, String rubric, double temperature, int votes,
                        int maxOutputTokens) { }

    /**
     * @param budgetUsd      default cap for one eval run (every trial and every judge vote, shadow price for local)
     * @param trialBudgetUsd cap for one trial; reserved from the run's budget before the trial starts
     * @param trials         default trials per (version, case)
     */
    public record Run(double budgetUsd, double trialBudgetUsd, int trials) { }

    /**
     * @param shadowQueue          shadow runs waiting at most; past that, a copy is dropped (and counted)
     * @param reopenWindow         a new conversation about the same order within this window reopens the first
     * @param randomReviewPercent  share of unflagged conversations sampled for review, so silent failures are seen
     */
    public record Online(int shadowQueue, Duration reopenWindow, int randomReviewPercent) { }
}
