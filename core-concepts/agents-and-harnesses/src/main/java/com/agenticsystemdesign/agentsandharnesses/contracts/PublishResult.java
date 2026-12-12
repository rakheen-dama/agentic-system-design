package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * What the code host did with an approved change.
 *
 * @param revision    the published revision (PUBLISHED, ALREADY_PUBLISHED), else null
 * @param currentHead the destination's head when the publish ran; on BASE_MOVED, what to rebase onto
 */
public record PublishResult(Kind kind, String revision, String currentHead) {

    public enum Kind {
        PUBLISHED,
        /** A retry found the publication its first attempt made (same idempotency key). */
        ALREADY_PUBLISHED,
        /** The destination moved since the approved base: rebase, re-verify, ask again. */
        BASE_MOVED
    }
}
