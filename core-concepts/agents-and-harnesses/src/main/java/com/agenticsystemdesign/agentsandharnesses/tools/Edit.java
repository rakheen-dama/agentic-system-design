package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.tools.WorkspaceTrees.EditConflictException;
import java.util.Map;

/**
 * One recorded change to the workspace, as a row of {@code workspace_edits}. Applying it is a pure function of the
 * tree, so replaying the same edits on the same base gives the same bytes on any worker.
 *
 * <p>A REPLACE keeps the file's line endings: if {@code oldText} isn't in a CRLF file as given (the model copies
 * lines, which have lost their {@code \r}), it is matched, and replaced, with CRLF line ends.
 *
 * @param path    normalised and relative ({@link PathGuard#relative})
 * @param oldText REPLACE only: must appear exactly once
 * @param newText REPLACE and WRITE
 */
record Edit(String path, Op op, String oldText, String newText) {

    enum Op { REPLACE, WRITE, DELETE }

    /**
     * Applies this edit to {@code tree} in place.
     *
     * @return the 1-based line the change starts at (1 for WRITE and DELETE)
     * @throws EditConflictException if it doesn't apply, with a reason the model can act on
     */
    int applyTo(Map<String, String> tree) {
        String content = tree.get(path);
        switch (op) {
            case WRITE -> {
                if (newText.equals(content)) {
                    throw new EditConflictException(path + " already has exactly this content: the edit changes nothing.");
                }
                for (String other : tree.keySet()) {
                    if (other.startsWith(path + "/") || path.startsWith(other + "/")) {
                        throw new EditConflictException("'" + path + "' can't be a file: "
                                + (other.startsWith(path + "/") ? "it is a folder." : other + " is a file."));
                    }
                }
                tree.put(path, newText);
                return 1;
            }
            case DELETE -> {
                if (content == null) {
                    throw new EditConflictException("No file at '" + path + "' to delete.");
                }
                tree.remove(path);
                return 1;
            }
            default -> {
                if (content == null) {
                    throw new EditConflictException("No file at '" + path + "'. To create a file use action write.");
                }
                String from = oldText;
                String to = newText;
                if (count(content, from) == 0 && content.contains("\r\n")) {
                    from = crlf(from);
                    to = crlf(to);
                }
                int found = count(content, from);
                if (found != 1) {
                    throw new EditConflictException(found == 0
                            ? "old_text was not found in " + path + ". Read the file again and copy the text exactly, "
                                    + "without the line numbers."
                            : "old_text appears " + found + " times in " + path + ". Include more of the surrounding "
                                    + "lines so it matches exactly once.");
                }
                if (from.equals(to)) {
                    throw new EditConflictException("old_text and new_text are the same: the edit changes nothing.");
                }
                int at = content.indexOf(from);
                tree.put(path, content.substring(0, at) + to + content.substring(at + from.length()));
                return 1 + (int) content.substring(0, at).chars().filter(c -> c == '\n').count();
            }
        }
    }

    private static String crlf(String text) {
        return text.replace("\r\n", "\n").replace("\n", "\r\n");
    }

    private static int count(String text, String part) {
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
