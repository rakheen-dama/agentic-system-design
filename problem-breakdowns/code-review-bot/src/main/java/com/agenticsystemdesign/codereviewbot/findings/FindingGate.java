package com.agenticsystemdesign.codereviewbot.findings;

import com.agenticsystemdesign.codereviewbot.findings.Finding.Evidence;
import com.agenticsystemdesign.codereviewbot.findings.Finding.Severity;
import com.agenticsystemdesign.codereviewbot.snapshot.Side;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import tools.jackson.databind.JsonNode;

/**
 * Reads the model's findings and refuses any that couldn't be posted or can't be backed up.
 *
 * <p>Guarantee: an accepted finding sits on a line the pull request changed and cites only code the harness showed
 * this reviewer. What it can't tell is whether the finding is true: that is the verifier's job.
 */
public final class FindingGate {

    static final int MAX_TEXT = 1200;

    /** Either the accepted findings, or what is wrong, in words the model can act on. */
    public record Result(List<Finding> findings, List<String> problems) {

        public boolean accepted() {
            return problems.isEmpty();
        }
    }

    private FindingGate() { }

    /**
     * @param anchors the changed lines of each file
     * @param shown   whether this author was shown that code
     */
    public static Result check(JsonNode arguments, Map<String, ? extends Set<Integer>> anchors,
                               Predicate<Evidence> shown, int maxFindings) {
        JsonNode list = arguments.path("findings");
        List<Finding> findings = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        if (!list.isArray()) {
            return new Result(findings, List.of("findings must be a list (empty if there are no bugs)."));
        }
        if (list.size() > maxFindings) {
            return new Result(findings, List.of("At most " + maxFindings + " findings: keep the most serious."));
        }
        int n = 0;
        for (JsonNode node : list) {
            String which = "Finding " + ++n + ": ";
            String path = node.path("path").asString("");
            int line = node.path("line").asInt(0);
            Set<Integer> lines = anchors.get(path);
            if (lines == null) {
                problems.add(which + "path must be a file this pull request changes. Cite other files as evidence.");
            } else if (!lines.contains(line)) {
                problems.add(which + "line must be a changed line of that file: " + lines + ".");
            }
            String explanation = node.path("explanation").asString("").strip();
            if (explanation.isEmpty() || explanation.length() > MAX_TEXT) {
                problems.add(which + "explanation must have 1 to " + MAX_TEXT + " characters.");
            }
            Severity severity = null;
            try {
                severity = Severity.valueOf(node.path("severity").asString(""));
            } catch (IllegalArgumentException e) {
                problems.add(which + "severity must be LOW, MEDIUM or HIGH.");
            }
            List<Evidence> evidence = evidence(node.path("evidence"), shown, which, problems);
            if (evidence.isEmpty()) {
                problems.add(which + "cite at least one range of code you have read.");
            }
            findings.add(new Finding(path, line, severity, explanation, evidence));
        }
        return new Result(problems.isEmpty() ? findings : List.of(), problems);
    }

    /** The cited ranges that were shown; each one that wasn't is a problem. Shared with the verifier's verdict. */
    public static List<Evidence> evidence(JsonNode list, Predicate<Evidence> shown, String which,
                                          List<String> problems) {
        List<Evidence> evidence = new ArrayList<>();
        for (JsonNode node : list) {
            int start = node.path("start_line").asInt(0);
            var cited = new Evidence("BASE".equals(node.path("revision").asString("HEAD")) ? Side.BASE : Side.HEAD,
                    node.path("path").asString(""), start, node.path("end_line").asInt(start));
            if (shown.test(cited)) {
                evidence.add(cited);
            } else {
                problems.add(which + "you haven't read all of the lines cited as evidence. Read them, or cite only "
                        + "lines you were shown.");
            }
        }
        return evidence;
    }
}
