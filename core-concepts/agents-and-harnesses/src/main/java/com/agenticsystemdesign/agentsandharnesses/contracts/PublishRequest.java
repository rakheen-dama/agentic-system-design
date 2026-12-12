package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.Map;

/**
 * Asks the code host to move a branch to a new tree.
 *
 * @param idempotencyKey {@code runId:snapshotHash}: a second request with the same key finds the first one's result
 * @param branch         the destination, from policy
 * @param expectedHead   the approved base: the branch moves only if it is still there (compare-and-set)
 * @param files          the whole new tree
 * @param approvedBy     the maintainer who approved it
 */
public record PublishRequest(String idempotencyKey, String branch, String expectedHead, Map<String, String> files,
                             String message, String approvedBy, String snapshotHash) {

    public PublishRequest {
        files = Map.copyOf(files);
    }
}
