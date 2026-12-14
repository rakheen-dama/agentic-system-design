package com.agenticsystemdesign.incidentinvestigationagent.sources;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The source systems as one realm sees them: metrics, the error tracker, logs, change history and code. Raw results,
 * in each system's own names (Sentry project, log stream, repo); shaping them for a model is the tool layer's job.
 *
 * <p>Guarantees: point-in-time reads (nothing after the realm's {@code asOf}); read-only (it holds a READ credential,
 * and no method changes anything); a source that is down throws {@link SourceUnavailableException}, never answers
 * empty.
 */
public interface Sources {

    List<Sample> metrics(String service, String metric, Instant from, Instant to);

    List<ErrorEvent> errors(String project, Instant from, Instant to);

    /**
     * @param contains text the line must contain (case-insensitive), or null
     * @param level    a normalised level (ERROR, WARN, ...) that matches each of its spellings ({@link LogLevel}:
     *                 WARN finds WARNING), or null for all
     */
    LogPage logs(String stream, String contains, String level, Instant from, Instant to, int limit);

    /** @param service a catalog service id, or null for every service */
    List<Change> changes(String service, Instant from, Instant to);

    Optional<Commit> commitDiff(String repo, String sha);

    /** The files of a repository at a revision, by path (empty if the revision isn't visible). */
    Map<String, String> repoFiles(String repo, String sha);
}
