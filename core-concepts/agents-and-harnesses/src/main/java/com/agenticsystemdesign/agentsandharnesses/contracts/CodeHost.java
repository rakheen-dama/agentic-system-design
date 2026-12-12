package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * Port: where the code lives and where approved changes go. Laptop: {@code LocalCodeHost} on Postgres; production:
 * GitHub with a deterministic branch and the expected head.
 */
public interface CodeHost {

    /** @throws java.util.NoSuchElementException for an unknown revision */
    CodeRevision revision(String id);

    /** The revision a branch points at now. */
    String head(String branch);

    /** Publishes at most once per key, and only onto the expected head; see {@link PublishResult.Kind}. */
    PublishResult publish(PublishRequest request);
}
