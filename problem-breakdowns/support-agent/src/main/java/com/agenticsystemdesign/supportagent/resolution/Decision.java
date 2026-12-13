package com.agenticsystemdesign.supportagent.resolution;

/**
 * What a refund check decided. ELIGIBLE: a refund of the stated amount may be issued (subject to confirmation and
 * risk). RETURN_REQUIRED: only after the item comes back. NEEDS_EVIDENCE: the judge needs more from the customer.
 * NEEDS_PERSON: no policy lets the agent decide (warranty, store credit, a missing or conflicting policy).
 */
public enum Decision { ELIGIBLE, INELIGIBLE, RETURN_REQUIRED, NEEDS_EVIDENCE, NEEDS_PERSON }
