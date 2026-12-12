package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.agent.Subagent;
import com.agenticsystemdesign.agentsandharnesses.approval.ApprovalGate;
import com.agenticsystemdesign.agentsandharnesses.context.ArtifactStore;
import com.agenticsystemdesign.agentsandharnesses.gateway.ToolDefinition;
import com.agenticsystemdesign.agentsandharnesses.sandbox.Sandbox;
import com.agenticsystemdesign.agentsandharnesses.sandbox.TestRunner;
import com.agenticsystemdesign.agentsandharnesses.task.Findings;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every tool the harness can run: the definition the model sees and the code behind it. A definition alone does
 * nothing; the handler is what reads the file or runs the tests. Which of these a task actually gets is ToolScope's
 * decision.
 */
@Component
public class Tools {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Map<String, Tool> all = new LinkedHashMap<>();
    private final CodeHost codeHost;
    private final TestRunner tests;
    private final ArtifactStore artifacts;
    private final Findings findings;
    private final ApprovalGate approvals;
    private final ObjectProvider<Subagent> subagent;

    public Tools(CodeHost codeHost, TestRunner tests, ArtifactStore artifacts, Findings findings,
                 ApprovalGate approvals, ObjectProvider<Subagent> subagent) {
        this.codeHost = codeHost;
        this.tests = tests;
        this.artifacts = artifacts;
        this.findings = findings;
        this.approvals = approvals;
        this.subagent = subagent;

        add("search_code", Tool.Kind.READ,
                "Search every file in the workspace for a piece of text (case-insensitive). Returns matching lines "
                        + "as path:line: text. Use it to find where something is defined or used.",
                """
                {"type":"object","properties":{"query":{"type":"string"}},"required":["query"],
                 "additionalProperties":false}""", this::searchCode);
        add("read_file", Tool.Kind.READ,
                "Read a file in the workspace, with line numbers. path is relative to the workspace root, e.g. "
                        + "src/shop/Checkout.java.",
                """
                {"type":"object","properties":{"path":{"type":"string"}},"required":["path"],
                 "additionalProperties":false}""", this::readFile);
        add("edit_file", Tool.Kind.WRITE,
                "Change a file in the workspace: replace old_text with new_text. old_text must appear exactly once "
                        + "in the file; copy it exactly from read_file (without the line numbers).",
                """
                {"type":"object","properties":{"path":{"type":"string"},"old_text":{"type":"string"},
                 "new_text":{"type":"string","minLength":0}},"required":["path","old_text","new_text"],
                 "additionalProperties":false}""", this::editFile);
        add("run_tests", Tool.Kind.WRITE,
                "Compile the workspace and run its tests in a sandbox. name_prefix runs only the tests whose name "
                        + "starts with it, e.g. checkout.discount; leave it empty to run every test.",
                """
                {"type":"object","properties":{"name_prefix":{"type":"string"}},"additionalProperties":false}""",
                this::runTests);
        add("read_artifact", Tool.Kind.READ,
                "Read lines of a stored tool output, by the reference an earlier result gave (e.g. A-12).",
                """
                {"type":"object","properties":{"ref":{"type":"string"},"from_line":{"type":"integer"},
                 "to_line":{"type":"integer"}},"required":["ref"],"additionalProperties":false}""",
                this::readArtifact);
        add("note_finding", Tool.Kind.WRITE,
                "Save one thing you have established: a cause, a file that matters, a fix that did not work. Saved "
                        + "findings are kept if the run is stopped or the conversation is shortened.",
                """
                {"type":"object","properties":{"finding":{"type":"string"}},"required":["finding"],
                 "additionalProperties":false}""", this::noteFinding);
        add("investigate", Tool.Kind.READ,
                "Give one focused question to a helper agent with its own read-only tools. It reads what it needs "
                        + "and returns only its findings, e.g. 'Which callers of Money.format depend on how it "
                        + "rounds?'",
                """
                {"type":"object","properties":{"question":{"type":"string"}},"required":["question"],
                 "additionalProperties":false}""", this::investigate);
        add("read_prod_logs", Tool.Kind.READ,
                "Search production logs for a piece of text. The logs contain customer data.",
                """
                {"type":"object","properties":{"query":{"type":"string"}},"required":["query"],
                 "additionalProperties":false}""", (args, ctx) -> ToolResult.ok(ProdLogs.search(str(args, "query"))));
        add("publish_fix", Tool.Kind.CONTROL,
                "Propose publishing the workspace's changes to a destination. A maintainer must approve it first; "
                        + "the run pauses until they answer.",
                """
                {"type":"object","properties":{"destination":{"type":"string"},"summary":{"type":"string"}},
                 "required":["destination","summary"],"additionalProperties":false}""",
                (args, ctx) -> this.approvals.propose(ctx, str(args, "destination"), str(args, "summary")));
        add("finish_task", Tool.Kind.CONTROL,
                "End the task. status: done if you fixed it, blocked if you could not. answer: what was wrong and "
                        + "what you changed, or why you stopped. evidence: the test result that shows it.",
                """
                {"type":"object","properties":{"status":{"type":"string","enum":["done","blocked"]},
                 "answer":{"type":"string"},"evidence":{"type":"string"}},"required":["status","answer"],
                 "additionalProperties":false}""",
                (args, ctx) -> new ToolResult("Finished with status " + str(args, "status") + ".",
                        ToolResult.Outcome.OK, ToolResult.Signal.FINISH));
    }

    private void add(String name, Tool.Kind kind, String description, String schema, Tool.Handler handler) {
        all.put(name, new Tool(new ToolDefinition(name, description, JSON.readTree(schema)), kind, handler));
    }

    /** The tools named, in registry order: the same names always give the same definitions in the same order. */
    public Map<String, Tool> inScope(List<String> names) {
        Map<String, Tool> out = new LinkedHashMap<>();
        all.forEach((name, tool) -> {
            if (names.contains(name)) {
                out.put(name, tool);
            }
        });
        return out;
    }

    public static List<ToolDefinition> definitions(Map<String, Tool> tools) {
        return tools.values().stream().map(Tool::definition).toList();
    }

    private ToolResult searchCode(JsonNode args, ToolContext ctx) {
        List<String> hits = codeHost.search(ctx.dirs().workspace(), str(args, "query"), 30);
        return ToolResult.ok(hits.isEmpty() ? "no matches for '" + str(args, "query") + "'" : String.join("\n", hits));
    }

    private ToolResult readFile(JsonNode args, ToolContext ctx) {
        Path ws = ctx.dirs().workspace();
        Path file = WorkspacePaths.resolveInside(ws, str(args, "path"));
        if (Files.isDirectory(file)) {
            try (Stream<Path> files = Files.walk(file)) {
                return ToolResult.ok(String.join("\n", files.filter(f -> Files.isRegularFile(f,
                                java.nio.file.LinkOption.NOFOLLOW_LINKS)).sorted()
                        .map(f -> WorkspacePaths.display(ws, f)).toList()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        if (!Files.isRegularFile(file)) {
            throw new ToolException("No file at '" + str(args, "path") + "'. Use search_code to find the right path.");
        }
        List<String> lines = codeHost.read(file).lines().toList();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            out.append("%3d| %s%n".formatted(i + 1, lines.get(i)));
        }
        return ToolResult.ok(out.toString());
    }

    private ToolResult editFile(JsonNode args, ToolContext ctx) {
        String path = str(args, "path");
        List<String> published = approvals.published(ctx.task().id());
        if (!published.isEmpty()) {
            // What was approved is what was published; an edit now would make the workspace something nobody
            // approved (found by review). A further change is a new task.
            throw new ToolException("This task's change is already published (" + String.join(", ", published)
                    + "). It can't be edited any more; call finish_task.");
        }
        Path file = WorkspacePaths.resolveInside(ctx.dirs().workspace(), path);
        if (!Files.isRegularFile(file)) {
            throw new ToolException("No file at '" + path + "'. edit_file changes existing files only.");
        }
        String oldText = str(args, "old_text");
        try {
            String content = Files.readString(file, StandardCharsets.UTF_8);
            int count = occurrences(content, oldText);
            if (count == 0) {
                throw new ToolException("old_text was not found in " + path + ". Read the file again and copy the "
                        + "text exactly, without the line numbers.");
            }
            if (count > 1) {
                throw new ToolException("old_text appears " + count + " times in " + path + ". Include more of the "
                        + "surrounding lines so it matches exactly once.");
            }
            int at = content.indexOf(oldText);
            long line = 1 + content.substring(0, at).chars().filter(c -> c == '\n').count();
            Files.writeString(file, content.replace(oldText, str(args, "new_text")), StandardCharsets.UTF_8);
            return ToolResult.ok("Edited " + path + " at line " + line + ".");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private ToolResult runTests(JsonNode args, ToolContext ctx) {
        Sandbox.Result r = tests.run(ctx.dirs(), args.path("name_prefix").asString(""), ctx.millisLeft());
        if (r.unavailable()) {
            throw new ToolException("The tests did not run: " + r.output());
        }
        // No timing in the result: the trace has it, and the same run should read the same (see RunLimits).
        return ToolResult.ok((r.timedOut() ? "timed out" : "exit code " + r.exitCode()) + "\n" + r.output());
    }

    private ToolResult readArtifact(JsonNode args, ToolContext ctx) {
        int from = args.path("from_line").asInt(1);
        int to = args.path("to_line").asInt(from + 39);
        return ToolResult.ok(artifacts.read(ctx.task().id(), str(args, "ref"), from, to));
    }

    private ToolResult noteFinding(JsonNode args, ToolContext ctx) {
        findings.add(ctx.task().id(), ctx.scope().attempt(), str(args, "finding"));
        return ToolResult.ok("Saved.");
    }

    private ToolResult investigate(JsonNode args, ToolContext ctx) {
        return ToolResult.ok(subagent.getObject().investigate(str(args, "question"), ctx));
    }

    static String str(JsonNode args, String field) {
        return args.path(field).asString("");
    }

    private static int occurrences(String text, String part) {
        if (part.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length())) {
            count++;
        }
        return count;
    }
}
