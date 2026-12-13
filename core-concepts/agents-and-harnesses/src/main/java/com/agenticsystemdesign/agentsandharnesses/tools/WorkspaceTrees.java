package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import java.util.SortedMap;

/**
 * Seam between the workspace (tools package) and its readers (snapshot and rebase, publish package): the tree a
 * {@link WorkspaceRef} names, computed from the base revision plus the recorded edits. Pure derived state: the same
 * ref gives the same tree on any worker.
 */
public interface WorkspaceTrees {

    /**
     * The base revision's files with the first {@code editCount} edits of {@code editsRunId} replayed in order.
     *
     * @return path (relative, forward slashes) to content, sorted by path
     * @throws EditConflictException when an edit no longer applies (rebase onto a base that changed the same text)
     */
    SortedMap<String, String> tree(WorkspaceRef ref);

    final class EditConflictException extends RuntimeException {

        public EditConflictException(String message) {
            super(message);
        }
    }
}
