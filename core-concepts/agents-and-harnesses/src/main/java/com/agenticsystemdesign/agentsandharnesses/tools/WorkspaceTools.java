package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.Sandbox;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxJob;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import com.agenticsystemdesign.agentsandharnesses.tools.WorkspaceTrees.EditConflictException;
import com.agenticsystemdesign.agentsandharnesses.tools.Workspaces.Materialised;
import io.temporal.activity.Activity;
import io.temporal.activity.ActivityExecutionContext;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * The tools that work on a materialised workspace. Every path goes through {@link PathGuard} first, and only the
 * normalised path it returns is ever echoed, recorded or noted, never the model's raw string. Reads look at
 * the folder; an edit is checked against the tree and then recorded ({@link EditLog}), never written anywhere that
 * outlives the call; tests run in the {@link Sandbox} on this call's throwaway folder. Results hold nothing that
 * varies between identical calls (no timings), so the repeat check can compare them.
 */
@Component
class WorkspaceTools {

    private static final Pattern TEST_PREFIX = Pattern.compile("[A-Za-z0-9_.]{0,80}");
    private static final String TEST_SCRIPT = "javac -d /tmp/out $(find src test -name '*.java') "
            + "&& exec java -XX:-UsePerfData -XX:TieredStopAtLevel=1 -cp /tmp/out shop.Tests \"$1\"";
    private static final Pattern TEST_SUMMARY = Pattern.compile("\\d+ passed, \\d+ failed");
    private static final int MAX_HITS = 40;

    private final EditLog edits;
    private final Sandbox sandbox;
    private final long testTimeoutMillis;

    WorkspaceTools(EditLog edits, Sandbox sandbox, AgentProperties properties) {
        this.edits = edits;
        this.sandbox = sandbox;
        this.testTimeoutMillis = properties.sandbox().timeout().toMillis();
    }

    /** What a tool returns: the text the model reads, a one-line note, and whether an edit was recorded. */
    record Reply(String text, String note, boolean editApplied) {

        static Reply read(String text, String note) {
            return new Reply(text, note, false);
        }
    }

    Reply listFiles(Materialised ws, Arguments args) {
        Path folder = PathGuard.resolve(ws.workspace(), Objects.requireNonNullElse(args.text("path"), "."));
        String shown = display(ws, folder).isEmpty() ? "." : display(ws, folder);
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            throw new ToolError("No folder at '" + shown + "'" + (Files.exists(folder) ? " (it is a file: use read_file)" : "")
                    + ". Call list_files without a path to see everything.");
        }
        List<String> files = regularFiles(ws.workspace(), folder);
        return Reply.read(files.isEmpty() ? "(no files)" : String.join("\n", files),
                "list_files " + shown + ": " + files.size() + " files");
    }

    Reply readFile(Materialised ws, Arguments args) {
        Path file = PathGuard.resolve(ws.workspace(), args.text("path"));
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new ToolError("No file at '" + display(ws, file) + "'" + (Files.isDirectory(file) ? " (it is a folder)" : "")
                    + ". Use list_files or search_code to find the right path.");
        }
        List<String> lines = read(file).lines().toList();
        var out = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            out.append("%4d| %s%n".formatted(i + 1, lines.get(i)));
        }
        return Reply.read(out.toString(), "read_file " + display(ws, file) + ": " + lines.size() + " lines");
    }

    Reply searchCode(Materialised ws, Arguments args) {
        String query = args.text("query");
        if (query.isBlank()) {
            throw new ToolError("query is empty: give a piece of text to look for, e.g. SAVE10");
        }
        String needle = query.toLowerCase(Locale.ROOT);
        List<String> hits = new ArrayList<>();
        for (String path : regularFiles(ws.workspace(), ws.workspace())) {
            List<String> lines = read(ws.workspace().resolve(path)).lines().toList();
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).toLowerCase(Locale.ROOT).contains(needle)) {
                    hits.add(path + ":" + (i + 1) + ": " + lines.get(i).strip());
                }
            }
        }
        String text = hits.isEmpty() ? "no matches for '" + query + "'"
                : String.join("\n", hits.subList(0, Math.min(MAX_HITS, hits.size())))
                        + (hits.size() > MAX_HITS ? "\n... " + (hits.size() - MAX_HITS) + " more matches" : "");
        return Reply.read(text, "search_code '" + query + "': " + hits.size() + " matches");
    }

    /** Checks the edit against the tree it would change, then records it at {@code ref.editCount()}. */
    Reply editFile(Materialised ws, Arguments args, WorkspaceRef ref) {
        Path file = PathGuard.resolve(ws.workspace(), args.text("path"));
        String path = display(ws, file);
        if (path.isEmpty() || Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new ToolError("'" + (path.isEmpty() ? "." : path) + "' is a folder: edit_file changes one file.");
        }
        String action = Objects.requireNonNullElse(args.text("action"), "replace");
        Edit edit = switch (action) {
            case "write" -> new Edit(path, Edit.Op.WRITE, null, required(args, "new_text", action));
            case "delete" -> new Edit(path, Edit.Op.DELETE, null, null);
            default -> new Edit(path, Edit.Op.REPLACE, required(args, "old_text", action),
                    required(args, "new_text", action));
        };
        int line;
        try {
            line = edit.applyTo(new TreeMap<>(ws.tree()));
        } catch (EditConflictException e) {
            throw new ToolError(e.getMessage());
        }
        edits.record(ref.editsRunId(), ref.editCount(), edit);
        String text = switch (edit.op()) {
            case REPLACE -> "Edited " + path + " at line " + line + ".";
            case WRITE -> "Wrote " + path + " (" + edit.newText().lines().count() + " lines).";
            case DELETE -> "Deleted " + path + ".";
        };
        return new Reply(text, "edit_file " + path + ": " + action + " ok", true);
    }

    /** The harness's command, never the model's: the model may only pass a checked test-name prefix. */
    Reply runTests(Materialised ws, Arguments args, String label) {
        String prefix = Objects.requireNonNullElse(args.text("name_prefix"), "").strip();
        if (!TEST_PREFIX.matcher(prefix).matches()) {
            throw new ToolError("name_prefix may only hold letters, digits, '_' and '.', e.g. checkout.discount");
        }
        SandboxResult result = heartbeating(new SandboxJob(label, ws.workspace().toString(),
                List.of("sh", "-c", TEST_SCRIPT, "sh", prefix), testTimeoutMillis));
        String summary = result.output().lines().filter(l -> TEST_SUMMARY.matcher(l).matches()).reduce((a, b) -> b)
                .orElse(result.timedOut() ? "timed out" : "did not compile");
        String head = result.timedOut() ? "timed out after " + testTimeoutMillis / 1000 + " s"
                : "exit code " + result.exitCode();
        return Reply.read(head + "\n" + result.output(),
                "run_tests " + (prefix.isEmpty() ? "(all)" : prefix) + ": " + summary);
    }

    /**
     * Runs the sandbox while heartbeating, so a cancelled run (hard deadline) or a dying worker stops the test run
     * instead of waiting for it, and a lost worker is noticed at the heartbeat timeout.
     */
    private SandboxResult heartbeating(SandboxJob job) {
        ActivityExecutionContext activity = Activity.getExecutionContext();
        var task = new FutureTask<>(() -> sandbox.run(job));
        Thread.ofVirtual().name("sandbox-" + job.label()).start(task);
        try {
            while (true) {
                try {
                    return task.get(1, TimeUnit.SECONDS);
                } catch (TimeoutException stillRunning) {
                    activity.heartbeat(null); // throws once the activity is cancelled
                }
            }
        } catch (ExecutionException e) {
            throw Activity.wrap(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw Activity.wrap(e);
        } finally {
            task.cancel(true); // stops the sandbox call if we leave early; a no-op once it has finished
        }
    }

    private static String required(Arguments args, String name, String action) {
        String value = args.text(name);
        if (value == null) {
            throw new ToolError("action " + action + " needs " + name + ".");
        }
        return value;
    }

    private static List<String> regularFiles(Path workspace, Path folder) {
        try (Stream<Path> all = Files.walk(folder)) { // doesn't follow links
            return all.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .map(p -> workspace.relativize(p).toString().replace('\\', '/')).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String display(Materialised ws, Path file) {
        return ws.workspace().relativize(file).toString().replace('\\', '/');
    }
}
