/**
 * Component 4, run record and context. Guarantee: the full record is append-only and never rewritten; the prompt
 * fits the window, keeps decisions and failed attempts, and starts with a byte-identical prefix.
 *
 * <ul>
 *   <li>{@link com.agenticsystemdesign.agentsandharnesses.context.RunRecord}: {@code run_messages}, keyed by
 *       (run, seq) with seq chosen by the workflow, so a retry is a no-op.</li>
 *   <li>{@link com.agenticsystemdesign.agentsandharnesses.context.RecordedToolResults} and
 *       {@link com.agenticsystemdesign.agentsandharnesses.context.ArtifactStore}: long results become artifacts
 *       with an excerpt.</li>
 *   <li>{@link com.agenticsystemdesign.agentsandharnesses.context.ContextBuilder},
 *       {@link com.agenticsystemdesign.agentsandharnesses.context.FoldRule},
 *       {@link com.agenticsystemdesign.agentsandharnesses.context.ProgressNote}: the view the model gets, derived
 *       from the record.</li>
 *   <li>{@link com.agenticsystemdesign.agentsandharnesses.context.ModelActivitiesImpl} and
 *       {@link com.agenticsystemdesign.agentsandharnesses.context.RecordActivitiesImpl}: the activities that write
 *       the record.</li>
 * </ul>
 */
package com.agenticsystemdesign.agentsandharnesses.context;
