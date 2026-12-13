package com.agenticsystemdesign.evals.evalset;

import java.time.Instant;

/**
 * Where a case came from and who vouched for it. A case can't run without a reviewer.
 *
 * @param source     {@code curated} or {@code production:<conversation id>}
 * @param draftedBy  who wrote it (a person, or a model: then a person must review it)
 * @param reviewedBy who checked its input and expected outcome
 */
public record Provenance(String source, String draftedBy, String reviewedBy, Instant reviewedAt, String note) { }
