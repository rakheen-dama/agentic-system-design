package com.agenticsystemdesign.agentsandharnesses.publish;

import com.github.difflib.DiffUtils;
import com.github.difflib.UnifiedDiffUtils;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * The diff a maintainer reads before approving, file by file in path order (java-diff-utils, 3 lines of context).
 * Lines are split on {@code \n} only, so a {@code \r} stays in its line: a change of line endings shows up in the diff
 * instead of being approved unseen.
 */
final class UnifiedDiff {

    private static final int CONTEXT_LINES = 3;

    private UnifiedDiff() {
    }

    static String between(Map<String, String> base, Map<String, String> tree) {
        SortedSet<String> paths = new TreeSet<>(base.keySet());
        paths.addAll(tree.keySet());
        StringBuilder diff = new StringBuilder();
        for (String path : paths) {
            String before = base.get(path);
            String after = tree.get(path);
            if (Objects.equals(before, after)) {
                continue;
            }
            List<String> original = lines(before);
            List<String> revised = lines(after);
            UnifiedDiffUtils.generateUnifiedDiff(
                            before == null ? "/dev/null" : "a/" + path,
                            after == null ? "/dev/null" : "b/" + path,
                            original, DiffUtils.diff(original, revised), CONTEXT_LINES)
                    .forEach(line -> diff.append(line).append('\n'));
        }
        return diff.toString();
    }

    private static List<String> lines(String content) {
        return content == null ? List.of() : Arrays.asList(content.split("\n", -1));
    }
}
