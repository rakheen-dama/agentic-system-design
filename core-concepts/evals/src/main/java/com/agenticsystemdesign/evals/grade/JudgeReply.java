package com.agenticsystemdesign.evals.grade;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One judge answer, read strictly: {@code {"checks": [{"check", "explanation", "verdict"}]}}. A check whose entry is
 * missing, unknown, answered twice with different verdicts, or whose verdict isn't pass or fail gets no verdict
 * here, and a problem says why: the caller repairs once, then records UNGRADED. Nothing unusable becomes a pass.
 */
record JudgeReply(Map<String, Verdict> verdicts, Map<String, String> explanations, List<String> problems) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    static JudgeReply parse(String content, List<String> checks) {
        Map<String, Verdict> verdicts = new LinkedHashMap<>();
        Map<String, String> explanations = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        JsonNode root;
        try {
            root = JSON.readTree(stripFences(content));
        } catch (JacksonException e) {
            root = null;
        }
        if (root == null || !root.isObject()) {
            root = null;
            problems.add("the answer is not a JSON object");
        } else if (!root.path("checks").isArray()) {
            problems.add("the answer has no \"checks\" array");
        }
        Set<String> conflicting = new HashSet<>();
        for (JsonNode entry : root == null ? List.<JsonNode>of() : root.path("checks")) {
            String check = text(entry, "check");
            Verdict verdict = switch (text(entry, "verdict").toLowerCase(java.util.Locale.ROOT)) {
                case "pass" -> Verdict.PASS;
                case "fail" -> Verdict.FAIL;
                default -> null;
            };
            if (!checks.contains(check)) {
                problems.add("\"" + check + "\" is not one of the checks");
            } else if (verdict == null) {
                problems.add(check + ": the verdict must be pass or fail, not \"" + text(entry, "verdict") + "\"");
            } else if (verdicts.containsKey(check) && verdicts.get(check) != verdict) {
                conflicting.add(check);
            } else {
                verdicts.putIfAbsent(check, verdict);
                explanations.putIfAbsent(check, text(entry, "explanation").strip());
            }
        }
        for (String check : conflicting) {
            verdicts.remove(check);
            explanations.remove(check);
            problems.add(check + ": answered twice with different verdicts");
        }
        for (String check : checks) {
            if (!verdicts.containsKey(check) && !conflicting.contains(check)) {
                problems.add(check + ": missing");
            }
        }
        return new JudgeReply(verdicts, explanations, problems);
    }

    List<String> missing(List<String> checks) {
        return checks.stream().filter(c -> !verdicts.containsKey(c)).toList();
    }

    /** This answer's verdicts, with checks it lacks taken from {@code repair}. */
    JudgeReply fillFrom(JudgeReply repair) {
        Map<String, Verdict> v = new LinkedHashMap<>(verdicts);
        Map<String, String> e = new LinkedHashMap<>(explanations);
        repair.verdicts.forEach((check, verdict) -> {
            if (v.putIfAbsent(check, verdict) == null) {
                e.put(check, repair.explanations.get(check));
            }
        });
        return new JudgeReply(v, e, repair.problems);
    }

    private static String text(JsonNode entry, String field) {
        JsonNode n = entry.path(field);
        return n.isString() ? n.asString() : "";
    }

    /** Some models wrap JSON in a Markdown code fence even when asked not to. */
    private static String stripFences(String content) {
        String s = content.strip();
        if (s.startsWith("```")) {
            s = s.substring(s.indexOf('\n') + 1);
            s = s.endsWith("```") ? s.substring(0, s.length() - 3) : s;
        }
        return s;
    }
}
