package com.agenticsystemdesign.agentsandharnesses.context;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Large tool results live here, not in the prompt. The model gets an excerpt (the lines that matter, the head and
 * the tail) and a reference it can pass to read_artifact for more. A 200-line test log that is all PASS lines would
 * otherwise ride along in every later call.
 */
@Component
public class ArtifactStore {

    private static final Pattern INTERESTING = Pattern.compile("FAIL|ERROR|[Ee]xception|error:|warning:");

    private final JdbcClient db;

    public ArtifactStore(JdbcClient db) {
        this.db = db;
    }

    public String store(String taskId, String kind, String content) {
        long id = db.sql("insert into artifacts (task_id, kind, content, lines) values (?, ?, ?, ?) returning id")
                .params(taskId, kind, content, (int) content.lines().count()).query(Long.class).single();
        return "A-" + id;
    }

    /** Lines {@code from}..{@code to} (1-based, inclusive) of one of this task's artifacts. */
    public String read(String taskId, String ref, int from, int to) {
        long id;
        try {
            id = Long.parseLong(ref.replaceFirst("^A-", ""));
        } catch (NumberFormatException e) {
            throw new NoSuchElementException("no artifact " + ref);
        }
        // Scoped to the task: a reference from another task's run is not this task's to read.
        String content = db.sql("select content from artifacts where id = ? and task_id = ?").params(id, taskId)
                .query(String.class).optional().orElseThrow(() -> new NoSuchElementException("no artifact " + ref));
        List<String> lines = content.lines().toList();
        int start = Math.max(1, from);
        int end = Math.min(lines.size(), Math.max(start, to));
        StringBuilder out = new StringBuilder("[" + ref + " lines " + start + "-" + end + " of " + lines.size() + "]\n");
        for (int i = start; i <= end; i++) {
            out.append(i).append("| ").append(lines.get(i - 1)).append('\n');
        }
        return out.toString();
    }

    /** What the model sees instead of a big result: the reference, the first lines, every FAIL/ERROR line, the end. */
    public static String excerpt(String ref, String content, int maxChars) {
        List<String> lines = content.lines().toList();
        List<String> keep = new ArrayList<>();
        int head = Math.min(3, lines.size());
        for (int i = 0; i < lines.size(); i++) {
            if (i < head || i >= lines.size() - 3 || INTERESTING.matcher(lines.get(i)).find()) {
                keep.add((i + 1) + "| " + lines.get(i));
            }
        }
        StringBuilder out = new StringBuilder("[" + ref + ": " + lines.size() + " lines, " + content.length()
                + " chars. Showing the first and last lines and every FAIL/ERROR line. Call read_artifact with ref "
                + ref + " to see other lines.]\n");
        for (String line : keep) {
            if (out.length() + line.length() > maxChars) {
                out.append("... (more in ").append(ref).append(")\n");
                break;
            }
            out.append(line).append('\n');
        }
        return out.toString();
    }
}
