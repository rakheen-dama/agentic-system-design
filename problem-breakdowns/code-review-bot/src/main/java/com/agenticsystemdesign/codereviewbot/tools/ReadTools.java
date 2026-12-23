package com.agenticsystemdesign.codereviewbot.tools;

import com.agenticsystemdesign.codereviewbot.AgentProperties;
import com.agenticsystemdesign.codereviewbot.gateway.TokenEstimator;
import com.agenticsystemdesign.codereviewbot.gateway.ToolCall;
import com.agenticsystemdesign.codereviewbot.gateway.ToolDefinition;
import com.agenticsystemdesign.codereviewbot.graph.CodeGraph;
import com.agenticsystemdesign.codereviewbot.graph.CodeGraph.Place;
import com.agenticsystemdesign.codereviewbot.snapshot.GitRepositories;
import com.agenticsystemdesign.codereviewbot.snapshot.Lines;
import com.agenticsystemdesign.codereviewbot.snapshot.PinnedSnapshot;
import com.agenticsystemdesign.codereviewbot.snapshot.ReviewScope;
import com.agenticsystemdesign.codereviewbot.snapshot.Side;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The five ways a model can look at code. All of them read, and none takes a repository or a commit: those come from
 * the {@link ReviewScope}, so a request for other code can't even be written down.
 *
 * <p>Repository text is untrusted. Every line of it is shown behind its line number and a bar, which the text can't
 * remove, so a comment in the code can't pass for the harness's own words. That lowers the odds of an injection
 * working; what limits the damage is that these tools have nothing else to offer.
 */
@Component
public class ReadTools {

    /** @param ok false: the model's mistake, told to the model and counted toward the repair limit */
    public record Result(String text, boolean ok) { }

    private record Line(String path, int number, String text) { }

    public static final Set<String> GRAPH_TOOLS = Set.of("go_to_definition", "find_references");

    private static final int MAX_READ_LINES = 150;

    private final GitRepositories git;
    private final CodeGraph graph;
    private final ShownCode shown;
    private final JsonMapper json;
    private final int resultTokens;
    private final Map<String, ToolDefinition> definitions;

    ReadTools(GitRepositories git, CodeGraph graph, ShownCode shown, JsonMapper json, AgentProperties properties) {
        this.git = git;
        this.graph = graph;
        this.shown = shown;
        this.json = json;
        this.resultTokens = properties.context().resultTokens();
        String revision = "\"revision\":{\"type\":\"string\",\"enum\":[\"HEAD\",\"BASE\"],"
                + "\"description\":\"HEAD (default): with the pull request. BASE: before it.\"}";
        String place = "{\"type\":\"object\",\"properties\":{\"path\":{\"type\":\"string\"},"
                + "\"line\":{\"type\":\"integer\"},\"name\":{\"type\":\"string\",\"description\":"
                + "\"The name as written on that line, e.g. end\"}," + revision
                + "},\"required\":[\"path\",\"line\",\"name\"]}";
        List<ToolDefinition> all = List.of(
                tool("read_file", "Read lines of one file.",
                        "{\"type\":\"object\",\"properties\":{\"path\":{\"type\":\"string\"},"
                                + "\"start_line\":{\"type\":\"integer\"},\"end_line\":{\"type\":\"integer\"},"
                                + revision + "},\"required\":[\"path\"]}"),
                tool("search_code", "Find lines containing an exact piece of text.",
                        "{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\"},"
                                + "\"path_filter\":{\"type\":\"string\",\"description\":\"Only paths containing this\"},"
                                + revision + "},\"required\":[\"query\"]}"),
                tool("list_files", "List the files under a folder.",
                        "{\"type\":\"object\",\"properties\":{\"path\":{\"type\":\"string\"}," + revision
                                + "},\"required\":[]}"),
                tool("go_to_definition", "Where the Java type, method or field named at a place is declared.", place),
                tool("find_references", "Everywhere the Java type, method or field named at a place is used. "
                        + "Unlike search_code, it leaves out others that share the name.", place));
        Map<String, ToolDefinition> byName = new HashMap<>();
        all.forEach(d -> byName.put(d.name(), d));
        this.definitions = Map.copyOf(byName);
    }

    public List<ToolDefinition> definitions() {
        return definitions.values().stream().sorted((a, b) -> a.name().compareTo(b.name())).toList();
    }

    public boolean has(String tool) {
        return definitions.containsKey(tool);
    }

    /** Runs one call for {@code author} and records the lines it shows. An unknown tool is refused. */
    public Result run(ReviewScope scope, String author, ToolCall call) {
        if (!has(call.name())) {
            return mistake("There is no such tool here.");
        }
        try (PinnedSnapshot snapshot = git.pin(scope.repo(), scope.baseSha(), scope.headSha())) {
            JsonNode args = json.readTree(call.arguments());
            if (args == null || !args.isObject()) {
                return mistake("Arguments must be a JSON object.");
            }
            Side side = side(args);
            return switch (call.name()) {
                case "read_file" -> readFile(scope, author, snapshot, side, args);
                case "search_code" -> search(scope, author, snapshot, side, args);
                case "list_files" -> list(snapshot, side, args);
                case "go_to_definition" -> places(scope, author, snapshot, side, args, true);
                case "find_references" -> places(scope, author, snapshot, side, args, false);
                default -> mistake("There is no such tool here.");
            };
        } catch (JacksonException e) {
            return mistake("Arguments are not valid JSON.");
        } catch (BadArgument e) {
            return mistake(e.getMessage());
        }
    }

    private Result readFile(ReviewScope scope, String author, PinnedSnapshot snapshot, Side side, JsonNode args) {
        String path = text(args, "path");
        List<String> lines = snapshot.read(side, path).map(Lines::of).orElse(null);
        if (lines == null) {
            return mistake("No such file in this revision. Use list_files or search_code to find it.");
        }
        int start = number(args, "start_line", 1);
        int end = Math.min(number(args, "end_line", lines.size()), lines.size());
        if (lines.isEmpty()) {
            return new Result("(empty file)", true);
        }
        if (start < 1 || start > lines.size() || end < start) {
            return mistake("The file has lines 1 to " + lines.size() + ".");
        }
        List<Line> asked = new ArrayList<>();
        for (int n = start; n <= Math.min(end, start + MAX_READ_LINES - 1); n++) {
            asked.add(new Line(path, n, lines.get(n - 1)));
        }
        return show(scope, author, side, asked, end - start + 1);
    }

    private Result search(ReviewScope scope, String author, PinnedSnapshot snapshot, Side side, JsonNode args) {
        String query = text(args, "query");
        String filter = args.path("path_filter").asString("");
        List<Line> hits = new ArrayList<>();
        snapshot.files(side).forEach((path, text) -> {
            if (path.contains(filter)) {
                List<String> lines = Lines.of(text);
                for (int n = 1; n <= lines.size(); n++) {
                    if (lines.get(n - 1).contains(query)) {
                        hits.add(new Line(path, n, lines.get(n - 1)));
                    }
                }
            }
        });
        return hits.isEmpty() ? new Result("No line contains that text.", true)
                : show(scope, author, side, hits, hits.size());
    }

    private Result list(PinnedSnapshot snapshot, Side side, JsonNode args) {
        String folder = args.path("path").asString("");
        List<String> paths = snapshot.files(side).keySet().stream().filter(p -> p.startsWith(folder))
                .toList();
        var out = new StringBuilder();
        int listed = 0;
        for (String path : paths) {
            if (TokenEstimator.estimate(out + path) > resultTokens) {
                break;
            }
            out.append(path).append('\n');
            listed++;
        }
        return new Result(paths.isEmpty() ? "No files there." : out + more(listed, paths.size(), "files"), true);
    }

    private Result places(ReviewScope scope, String author, PinnedSnapshot snapshot, Side side, JsonNode args,
                          boolean definition) {
        String path = text(args, "path");
        int line = number(args, "line", 0);
        String name = text(args, "name");
        List<Place> found = definition ? graph.definitions(scope, side, path, line, name)
                : graph.references(scope, side, path, line, name);
        if (found.isEmpty()) {
            boolean known = !definition && !graph.definitions(scope, side, path, line, name).isEmpty();
            return known ? new Result("Nothing in the repository uses it.", true)
                    : mistake("The code graph has no '" + (Lines.printable(name) ? name : "?") + "' on that line. Give the "
                            + "line where the name is written, or use search_code.");
        }
        Map<String, List<String>> files = new HashMap<>();
        List<Line> lines = found.stream().map(p -> new Line(p.path(), p.line(), files.computeIfAbsent(p.path(),
                f -> Lines.of(snapshot.read(side, f).orElse(""))).get(p.line() - 1))).distinct().toList();
        return show(scope, author, side, lines, lines.size());
    }

    /** Numbered lines under their file's name, up to the result cap; what was left out is said, never hidden. */
    private Result show(ReviewScope scope, String author, Side side, List<Line> lines, int total) {
        var out = new StringBuilder();
        String file = null;
        int count = 0;
        for (Line line : lines) {
            String next = (line.path().equals(file) ? "" : side + " " + line.path() + "\n")
                    + "%5d| %s\n".formatted(line.number(), line.text());
            if (TokenEstimator.estimate(out + next) > resultTokens) {
                break;
            }
            out.append(next);
            file = line.path();
            shown.record(scope.reviewId(), author, side, line.path(), line.number(), line.number());
            count++;
        }
        return new Result(out + more(count, total, "lines"), true);
    }

    private static String more(int shown, int total, String what) {
        return shown >= total ? "" : "(%d of %d %s shown; ask for a narrower range)\n".formatted(shown, total, what);
    }

    private static Side side(JsonNode args) {
        return switch (args.path("revision").asString("HEAD")) {
            case "HEAD" -> Side.HEAD;
            case "BASE" -> Side.BASE;
            default -> throw new BadArgument("revision must be HEAD or BASE.");
        };
    }

    private static String text(JsonNode args, String name) {
        JsonNode value = args.path(name);
        if (!value.isString() || value.asString().isBlank()) {
            throw new BadArgument(name + " is required and must be text.");
        }
        return value.asString();
    }

    private static int number(JsonNode args, String name, int otherwise) {
        JsonNode value = args.path(name);
        if (value.isMissingNode() || value.isNull()) {
            return otherwise;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new BadArgument(name + " must be a whole number.");
        }
        return value.asInt();
    }

    private static Result mistake(String message) {
        return new Result(message, false);
    }

    private ToolDefinition tool(String name, String description, String schema) {
        return new ToolDefinition(name, description, json.readTree(schema));
    }

    private static final class BadArgument extends RuntimeException {

        BadArgument(String message) {
            super(message);
        }
    }
}
