package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.context.ToolResults;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolOutcome.Status;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolRequest;
import com.agenticsystemdesign.agentsandharnesses.temporal.Heartbeat;
import com.agenticsystemdesign.agentsandharnesses.tools.WorkspaceTools.Reply;
import com.agenticsystemdesign.agentsandharnesses.tools.WorkspaceTrees.EditConflictException;
import com.agenticsystemdesign.agentsandharnesses.tools.Workspaces.Materialised;
import io.temporal.activity.Activity;
import io.temporal.failure.ApplicationFailure;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.NoSuchElementException;
import org.springframework.stereotype.Component;

/**
 * Runs one tool call for the workflow, and sorts every way it can go wrong into one of three:
 * <ul>
 *   <li><b>The model's mistake</b> (garbled arguments, a missing file, an edit that matches twice, a path outside
 *       the workspace): an ERROR or REFUSED result the model reads and can act on. Retrying wouldn't help.</li>
 *   <li><b>Weather</b> (the code host or the database failing, the sandbox down): the exception propagates and
 *       Temporal retries the activity with backoff. The model never sees it.</li>
 *   <li><b>A harness bug</b> (an unknown base revision, an edit seq already taken, {@code investigate} sent here): a
 *       non-retryable failure, since every attempt would fail the same way.</li>
 * </ul>
 * The result goes to the run record at the call's seq ({@link ToolResults}, idempotent), never into workflow
 * history; the workflow gets a {@link ToolOutcome}. A tool outside {@code request.scope()} is REFUSED here too:
 * the workflow refuses it first, this is defence in depth.
 */
@Component
class ToolActivitiesImpl implements ToolActivities {

    private static final int ARTIFACT_LINES = 60;

    private final Workspaces workspaces;
    private final WorkspaceTools files;
    private final ToolResults results;
    private final int maxResultChars;

    ToolActivitiesImpl(Workspaces workspaces, WorkspaceTools files, ToolResults results, AgentProperties properties) {
        this.workspaces = workspaces;
        this.files = files;
        this.results = results;
        this.maxResultChars = properties.context().artifactThresholdChars() - 100;
    }

    /** Heartbeats while the tool runs ({@link Heartbeat}), so a dead worker is noticed and a cancelled run stops it. */
    @Override
    public ToolOutcome run(ToolRequest request) {
        ToolCall call = request.call();
        int attempt = Activity.getExecutionContext().getInfo().getAttempt();
        Outcome outcome = Heartbeat.whileRunning("tool-" + request.runId() + "-" + request.seq(),
                () -> outcome(request, attempt));
        results.record(request.runId(), request.seq(), call.id(), call.name(), outcome.text());
        return new ToolOutcome(call.id(), outcome.status(), hash(call, outcome.text()), !outcome.editApplied(),
                outcome.editApplied(), outcome.note());
    }

    private record Outcome(Status status, String text, String note, boolean editApplied) {

        static Outcome of(Status status, ToolCall call, String message) {
            String label = status == Status.ERROR ? "Error" : "Refused";
            String firstLine = message.lines().findFirst().orElse("");
            return new Outcome(status, label + ": " + message, PathGuard.shown(call.name()) + ": "
                    + label.toLowerCase() + ": "
                    + (firstLine.length() > 100 ? firstLine.substring(0, 100) + "..." : firstLine), false);
        }
    }

    private Outcome outcome(ToolRequest request, int attempt) {
        ToolCall call = request.call();
        ToolName tool = ToolName.fromWire(call.name()).orElse(null);
        if (tool == null) {
            return Outcome.of(Status.ERROR, call, "there is no tool named '" + PathGuard.shown(call.name())
                    + "'. Your tools: " + String.join(", ", request.scope().tools().stream().map(ToolName::wireName).toList()) + ".");
        }
        if (!request.scope().allows(tool)) {
            return Outcome.of(Status.REFUSED, call, call.name() + " is not available in this run.");
        }
        try {
            Reply reply = execute(tool, Arguments.parse(tool, call.argumentsJson()), request, attempt);
            return new Outcome(Status.OK, reply.text(), reply.note(), reply.editApplied());
        } catch (ToolError.Refused e) {
            return Outcome.of(Status.REFUSED, call, e.getMessage());
        } catch (ToolError e) {
            return Outcome.of(Status.ERROR, call, e.getMessage());
        } catch (NoSuchElementException | IllegalStateException | EditConflictException e) {
            throw ApplicationFailure.newNonRetryableFailureWithCause(e.getMessage(), "HarnessBug", e);
        }
    }

    private Reply execute(ToolName tool, Arguments args, ToolRequest request, int attempt) {
        return switch (tool) {
            case LIST_FILES, READ_FILE, SEARCH_CODE, EDIT_FILE, RUN_TESTS -> inWorkspace(tool, args, request, attempt);
            case READ_ARTIFACT -> readArtifact(request.runId(), args);
            case READ_PROD_LOGS -> {
                String query = args.text("query");
                if (query.isBlank()) {
                    throw new ToolError("query is empty: give a piece of text to look for, e.g. checkout");
                }
                String hits = ProdLogs.search(query);
                yield Reply.read(hits, "read_prod_logs '" + query + "': " + hits.lines().count() + " lines");
            }
            case FINISH_TASK -> {
                String summary = args.text("summary").strip();
                if (summary.isEmpty()) {
                    throw new ToolError("summary is empty: say what was wrong and what you changed or found.");
                }
                yield Reply.read("Finished: " + summary, "finish_task: " + summary.lines().findFirst().orElse(""));
            }
            case INVESTIGATE -> throw new IllegalStateException("investigate runs as a child workflow, never here");
        };
    }

    /**
     * A fresh folder for this one call, deleted when it returns. Its label ({@code tool-<run>-<seq>}) is unique to
     * this activity; the sandbox job adds the attempt ({@code #<attempt>}), so a retry's sandbox removes a stale
     * attempt's container and a stale attempt never removes the retry's.
     */
    private Reply inWorkspace(ToolName tool, Arguments args, ToolRequest request, int attempt) {
        String label = ("tool-" + request.runId() + "-" + request.seq()).replaceAll("[^A-Za-z0-9_.-]", "_");
        try (Materialised ws = workspaces.materialise(request.workspace(), label)) {
            return switch (tool) {
                case LIST_FILES -> files.listFiles(ws, args);
                case READ_FILE -> files.readFile(ws, args);
                case SEARCH_CODE -> files.searchCode(ws, args);
                case EDIT_FILE -> files.editFile(ws, args, request.workspace());
                case RUN_TESTS -> files.runTests(ws, args, label + "#" + attempt);
                default -> throw new IllegalStateException(tool + " doesn't use the workspace");
            };
        }
    }

    /** A window of an artifact, kept under the artifact threshold so reading it never makes another artifact. */
    private Reply readArtifact(String runId, Arguments args) {
        String ref = args.text("ref");
        String content = results.artifact(runId, ref).orElseThrow(() -> new ToolError("No artifact '" + ref
                + "' in this run. Use the reference an excerpt gave."));
        List<String> lines = content.lines().toList();
        int from = Math.max(1, args.integer("from_line", 1));
        int to = Math.min(Math.min(lines.size(), args.integer("to_line", from + ARTIFACT_LINES - 1)),
                from + ARTIFACT_LINES - 1);
        if (from > lines.size() || to < from) {
            throw new ToolError(ref + " has " + lines.size() + " lines; ask for from_line 1 to " + lines.size() + ".");
        }
        var out = new StringBuilder("lines " + from + "-" + to + " of " + lines.size() + ":\n");
        for (int i = from; i <= to; i++) {
            out.append("%4d| %s%n".formatted(i, lines.get(i - 1)));
        }
        String text = out.length() <= maxResultChars ? out.toString()
                : out.substring(0, maxResultChars) + "\n(cut at " + maxResultChars + " characters: ask for fewer lines)";
        return Reply.read(text, "read_artifact " + ref + ": lines " + from + "-" + to);
    }

    /** sha256 of tool + arguments + result: the same call getting the same answer hashes the same. */
    static String hash(ToolCall call, String result) {
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            for (String part : List.of(call.name(), Arguments.canonical(call.argumentsJson()), result)) {
                sha.update(part.getBytes(StandardCharsets.UTF_8));
                sha.update((byte) 0);
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
