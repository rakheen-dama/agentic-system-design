package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.Map;

/**
 * An immutable tree on the code host.
 *
 * @param parent the revision it was made on, or null for the first
 * @param files  path (relative, forward slashes) to content, for the whole tree
 */
public record CodeRevision(String id, String parent, Map<String, String> files) {

    public CodeRevision {
        files = Map.copyOf(files);
    }
}
