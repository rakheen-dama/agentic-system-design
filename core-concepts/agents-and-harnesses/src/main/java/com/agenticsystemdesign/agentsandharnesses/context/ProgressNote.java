package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.ToolCall;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The summary that stands in for older exchanges, written by code from the run log (no model call, so it can't
 * drop a fact): the findings, the files read, every edit made and every test run with its failures, in order. An
 * edit followed by a failing test is a fix that was tried and didn't work: the note keeps both, so the agent doesn't
 * try it again. It is rewritten from the whole log each time, never from an earlier note, so nothing fades.
 */
public final class ProgressNote {

    private ProgressNote() { }

    public static String write(List<String> findings, List<Message> older) {
        Map<String, String> results = new HashMap<>();
        for (Message m : older) {
            if (m.role() == Message.Role.TOOL) {
                results.put(m.toolCallId(), m.content());
            }
        }
        Set<String> read = new LinkedHashSet<>();
        List<String> steps = new ArrayList<>();
        for (Message m : older) {
            if (m.role() == Message.Role.USER) {
                steps.add("harness: " + clip(m.content()));
            }
            for (ToolCall c : m.toolCalls()) {
                String result = results.getOrDefault(c.id(), "");
                String args = c.arguments() == null ? c.rawArguments() : "";
                switch (c.name()) {
                    case "read_file" -> read.add(c.arguments() == null ? args : c.arguments().path("path").asString(""));
                    case "edit_file" -> steps.add(c.arguments() == null
                            ? "edit (arguments did not parse): " + firstLine(result)
                            : "edit " + c.arguments().path("path").asString("") + ": '"
                                    + clip(c.arguments().path("old_text").asString("")) + "' -> '"
                                    + clip(c.arguments().path("new_text").asString("")) + "' (" + firstLine(result) + ")");
                    case "run_tests" -> steps.add("run_tests " + (c.arguments() == null ? ""
                            : c.arguments().path("name_prefix").asString("")) + ": " + testSummary(result));
                    default -> { }
                }
            }
        }
        StringBuilder note = new StringBuilder("Progress so far (older steps were shortened; the full record is "
                + "kept by the harness):\n");
        if (!findings.isEmpty()) {
            note.append("Findings:\n");
            findings.forEach(f -> note.append("- ").append(f).append('\n'));
        }
        if (!read.isEmpty()) {
            note.append("Files read: ").append(String.join(", ", read)).append('\n');
        }
        if (!steps.isEmpty()) {
            note.append("Edits, test runs and harness notes, in order:\n");
            steps.forEach(s -> note.append("- ").append(s).append('\n'));
        }
        return note.toString().strip();
    }

    private static String testSummary(String result) {
        // A big result is an artifact excerpt with numbered lines ("12| FAIL ..."): strip the numbers first.
        List<String> keep = result.lines().map(l -> l.replaceFirst("^\\d+\\| ", ""))
                .filter(l -> l.startsWith("FAIL") || l.matches("\\d+ passed, \\d+ failed") || l.contains("error:"))
                .limit(6).toList();
        return keep.isEmpty() ? firstLine(result) : String.join("; ", keep);
    }

    private static String firstLine(String s) {
        return s.lines().findFirst().orElse("");
    }

    private static String clip(String s) {
        String one = s.replace('\n', ' ').strip();
        return one.length() <= 120 ? one : one.substring(0, 120) + "...";
    }
}
