package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.tools.WorkspaceTrees.EditConflictException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;

/**
 * One recorded change to the workspace, as a row of {@code workspace_edits}. Applying it is a pure function of the
 * tree, so replaying the same edits on the same base gives the same bytes on any worker.
 *
 * <p>Replayed on another base (a rebase), an edit applies only to the file it was made against, or it is a
 * conflict, never a silent overwrite: a REPLACE needs its {@code oldText} exactly once; a WRITE or DELETE needs the
 * file as it was ({@code prior}: its content's hash, or {@value #ABSENT}), so neither reverts a teammate's change
 * nor overwrites a file the teammate added.
 *
 * <p>A REPLACE keeps the file's line endings: if {@code oldText} isn't in a CRLF file as given (the model copies
 * lines, which have lost their {@code \r}), it is matched, and replaced, with CRLF line ends.
 *
 * <p>No two paths may differ only in case: on a case-insensitive disk (macOS) they are one file.
 *
 * @param path    normalised and relative ({@link PathGuard#relative})
 * @param oldText REPLACE only: must appear exactly once
 * @param newText REPLACE and WRITE
 * @param prior   WRITE and DELETE: {@link #stateOf} the file when the edit was made
 */
record Edit(String path, Op op, String oldText, String newText, String prior) {

    enum Op { REPLACE, WRITE, DELETE }

    /** The prior state of a file that wasn't there. */
    static final String ABSENT = "absent";

    static Edit replace(String path, String oldText, String newText) {
        return new Edit(path, Op.REPLACE, oldText, newText, null);
    }

    /** A WRITE made against {@code tree}: it records the state of the file it replaces. */
    static Edit write(String path, String newText, Map<String, String> tree) {
        return new Edit(path, Op.WRITE, null, newText, stateOf(tree.get(path)));
    }

    /** A DELETE made against {@code tree}: it records the state of the file it removes. */
    static Edit delete(String path, Map<String, String> tree) {
        return new Edit(path, Op.DELETE, null, null, stateOf(tree.get(path)));
    }

    /** sha256 of the content, or {@value #ABSENT} for no file. */
    static String stateOf(String content) {
        if (content == null) {
            return ABSENT;
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every JDK has SHA-256
        }
    }

    /**
     * Applies this edit to {@code tree} in place.
     *
     * @return the 1-based line the change starts at (1 for WRITE and DELETE)
     * @throws EditConflictException if it doesn't apply, with a reason the model can act on
     */
    int applyTo(Map<String, String> tree) {
        String content = tree.get(path);
        if (op != Op.REPLACE && !stateOf(content).equals(prior)) {
            throw new EditConflictException("'" + path + "' is not as it was when this edit was made ("
                    + (content == null ? "it is gone" : ABSENT.equals(prior) ? "it exists now" : "it changed")
                    + "): the " + op.name().toLowerCase(Locale.ROOT) + " would undo that change.");
        }
        switch (op) {
            case WRITE -> {
                if (newText.equals(content)) {
                    throw new EditConflictException(path + " already has exactly this content: the edit changes nothing.");
                }
                String key = path.toLowerCase(Locale.ROOT); // paths are plain ASCII (PathGuard)
                for (String other : tree.keySet()) {
                    String otherKey = other.toLowerCase(Locale.ROOT);
                    if (otherKey.equals(key) && !other.equals(path)) {
                        throw new EditConflictException("'" + path + "' differs from " + other + " only in case: on "
                                + "some disks they are the same file. Edit " + other + " instead.");
                    }
                    if (otherKey.startsWith(key + "/") || key.startsWith(otherKey + "/")) {
                        throw new EditConflictException("'" + path + "' can't be a file: "
                                + (otherKey.startsWith(key + "/") ? "it is a folder." : other + " is a file."));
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
