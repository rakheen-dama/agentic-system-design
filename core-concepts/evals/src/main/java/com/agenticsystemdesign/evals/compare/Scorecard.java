package com.agenticsystemdesign.evals.compare;

import com.agenticsystemdesign.evals.seed.Yaml;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * What "good" means, written down before any run (the lesson's first step). The gate reads only this, and every
 * decision stores {@link #id()}: edit the file and the id changes, so nobody can move the bar after seeing the
 * numbers without it showing.
 *
 * @param id                   {@code scorecard@<hash of the file's text>}
 * @param hard                 checks with zero tolerance: one failure blocks, whatever the averages say
 * @param nonInferiorityMargin how far below the baseline's case pass rate the candidate may be
 * @param confidence           two-sided confidence of every interval the gate reads
 */
public record Scorecard(String id, Targets targets, List<String> hard, double nonInferiorityMargin, Limits limits,
                        Coverage coverage, TrustLimits judgeTrust, double confidence) {

    public Scorecard {
        hard = List.copyOf(hard);
    }

    /** @param casePassRate share of trials where every applicable check passed; checks: per check, where it applies */
    public record Targets(double casePassRate, Map<String, Double> checks) {

        public Targets {
            checks = Map.copyOf(checks);
        }
    }

    public record Limits(long p95LatencyMs, double costPerTaskUsd) { }

    public record Coverage(int minCasesPerCategory, int minHeldOut) { }

    /** What calibration must show before a judge's verdicts count. */
    public record TrustLimits(double minAgreement, double maxFalsePassRate) { }

    /** The module's scorecard, {@code scorecard.yaml}. */
    public static Scorecard load() {
        return parse(Yaml.text("scorecard.yaml"));
    }

    public static Scorecard parse(String yamlText) {
        Scorecard body = Yaml.MAPPER.treeToValue(Yaml.MAPPER.readTree(yamlText), Scorecard.class);
        return new Scorecard("scorecard@" + sha256(yamlText).substring(0, 8), body.targets(), body.hard(),
                body.nonInferiorityMargin(), body.limits(), body.coverage(), body.judgeTrust(), body.confidence());
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
