package com.agenticsystemdesign.incidentinvestigationagent.notify;

/**
 * What the final report says.
 *
 * @param proposalSeq the reported proposal, or null
 * @param verdict     the verdict the report goes by (the model's SUPPORTED for LIKELY), or null
 * @param checkedBy   which check gave it (TIMELINE, MODEL), or null
 */
public record ReportInput(ReportLabel label, Integer proposalSeq, String verdict, String checkedBy, String text) { }
