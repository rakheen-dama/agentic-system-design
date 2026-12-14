package com.agenticsystemdesign.supportagent.cases;

import java.util.List;
import java.util.Optional;

/** Port (WP1): the {@code cases} table. */
public interface CaseStore {

    /**
     * The case this customer opened with this first client message id, creating it if there is none: a retried first
     * POST finds the case it created.
     */
    CaseRef openOrFind(String customerId, String firstClientMessageId);

    Optional<CaseRef> find(String caseId);

    /** The case if this customer owns it; empty for another customer's case (indistinguishable from none). */
    Optional<CaseRef> findOwned(String caseId, String customerId);

    /** The workflow's projection of who handles the case (written only by the case workflow's activities). */
    void setOwner(String caseId, Owner owner, String repId);

    /** The customer's cases, newest first. */
    List<CaseRef> recentFor(String customerId, int limit);
}
