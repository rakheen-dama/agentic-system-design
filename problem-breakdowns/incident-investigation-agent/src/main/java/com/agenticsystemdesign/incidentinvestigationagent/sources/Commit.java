package com.agenticsystemdesign.incidentinvestigationagent.sources;

import java.time.Instant;

/** A commit in a repository, with its unified diff. */
public record Commit(String repo, String sha, String parent, Instant ts, String message, String diff) { }
