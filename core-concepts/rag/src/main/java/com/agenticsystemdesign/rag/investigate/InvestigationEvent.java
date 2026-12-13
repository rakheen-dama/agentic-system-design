package com.agenticsystemdesign.rag.investigate;

/**
 * Progress the user sees while an investigation runs: an agentic answer takes many seconds, and "Checking payment
 * delivery for INV-88412..." is better than a spinner.
 *
 * @param type      step, tool-call, tool-result, refused, cap or answer
 * @param step      the model turn it belongs to
 * @param text      one line for a person
 * @param label     the label a tool result was filed under (S3, D1), or null
 * @param elapsedMs since the investigation started
 */
public record InvestigationEvent(String type, int step, String text, String label, long elapsedMs) { }
