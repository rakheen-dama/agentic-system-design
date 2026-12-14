package com.agenticsystemdesign.incidentinvestigationagent.sources;

import java.time.Instant;

/**
 * A change to production: a deploy, a config change, a feature flag or a scheduled job.
 *
 * @param kind DEPLOY | CONFIG | FLAG | JOB
 * @param ref  {@code repo@sha} of the commit behind it, or null
 */
public record Change(String changeId, String kind, String service, Instant ts, String author, String summary,
                     String ref, String before, String after) { }
