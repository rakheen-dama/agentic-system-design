package com.agenticsystemdesign.agentsandharnesses.context;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Tool results too long for the prompt, in {@code artifacts} (production: object storage).
 *
 * <p>Guarantee: an artifact is written once and belongs to one run. Its id is {@code runId:seq}, chosen by the
 * workflow, so a retry finds the first content; it is only ever read back for the run that owns it.
 */
@Component
public class ArtifactStore {

    /** Lines an excerpt keeps besides the head and the tail: whatever says something went wrong. */
    private static final Pattern WORTH_KEEPING = Pattern.compile("FAIL|ERROR|[Ee]rror|[Ee]xception|expected");
    private static final int HEAD = 3;
    private static final int TAIL = 3;

    private final JdbcClient db;

    public ArtifactStore(JdbcClient db) {
        this.db = db;
    }

    public static String idFor(String runId, int seq) {
        return runId + ":" + seq;
    }

    /** Stores {@code content} unless the id exists; returns what is stored under the id. */
    public String saveIfAbsent(String runId, int seq, String content) {
        String id = idFor(runId, seq);
        db.sql("""
                insert into artifacts (id, run_id, seq, content, chars) values (?, ?, ?, ?, ?)
                on conflict (id) do nothing""")
                .params(id, runId, seq, content, content.length())
                .update();
        return find(runId, id).orElseThrow();
    }

    /** The artifact's content, only if it belongs to {@code runId}. */
    public Optional<String> find(String runId, String id) {
        return db.sql("select content from artifacts where id = ? and run_id = ?")
                .params(id, runId)
                .query(String.class)
                .optional();
    }

    /**
     * What the model sees instead of the whole result: a reference, the first and last lines and every line that
     * reports a failure, at most {@code maxChars}.
     */
    public static String excerpt(String id, String toolName, String content, int maxChars) {
        List<String> lines = content.lines().toList();
        // The ref is quoted and named as read_artifact's argument: written bare ("artifact run-x:28: the..."), the
        // id's own colon ran into the sentence's, and qwen3.5:4b passed "run-x" 4 times out of 4 (2026-12-13).
        var out = new StringBuilder("[artifact ref=\"" + id + "\": the " + toolName + " result is " + lines.size()
                + " lines, " + content.length() + " chars. Shown: the first and last lines and every line that reports"
                + " a failure. read_artifact with ref \"" + id + "\" returns the rest.]\n");
        for (int i = 0; i < lines.size(); i++) {
            boolean keep = i < HEAD || i >= lines.size() - TAIL || WORTH_KEEPING.matcher(lines.get(i)).find();
            if (!keep) {
                continue;
            }
            String line = (i + 1) + "| " + lines.get(i) + "\n";
            if (out.length() + line.length() > maxChars) {
                out.append("... (more in ").append(id).append(")\n");
                break;
            }
            out.append(line);
        }
        return out.toString();
    }
}
