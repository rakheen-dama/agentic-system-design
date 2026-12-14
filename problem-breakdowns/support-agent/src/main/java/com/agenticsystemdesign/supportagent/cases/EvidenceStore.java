package com.agenticsystemdesign.supportagent.cases;

import java.time.Instant;
import java.util.List;

/**
 * Port (WP1): evidence the customer files for a claim (the {@code evidence} table). Only the customer's evidence
 * endpoint writes it; the judge's packet reads every row for the item, not a selection.
 */
public interface EvidenceStore {

    record Evidence(String evidenceId, String caseId, String customerId, String orderId, String itemId, String text,
                    Instant createdAt) { }

    /** Files it, or returns the row already filed with this id (a retried request). */
    Evidence file(String evidenceId, String caseId, String customerId, String orderId, String itemId, String text);

    /** Everything this customer filed about this item, on any case, oldest first. */
    List<Evidence> forItem(String customerId, String orderId, String itemId);
}
