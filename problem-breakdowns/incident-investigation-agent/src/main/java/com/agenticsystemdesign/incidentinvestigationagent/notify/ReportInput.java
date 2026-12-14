package com.agenticsystemdesign.incidentinvestigationagent.notify;

/**
 * What the final report says.
 *
 * @param proposalSeq the reported proposal, or null
 * @param verdict     its verdict (SUPPORTED for LIKELY), or null
 */
public record ReportInput(ReportLabel label, Integer proposalSeq, String verdict, String text) { }
