package com.agenticsystemdesign.evals.evalset;

import java.util.List;
import java.util.Optional;

/**
 * The eval set. Cases enter only through {@link #admit}, which needs a reviewer; an admitted version never
 * changes. The active set is the latest version of every case that isn't retired.
 */
public interface CaseStore {

    List<StoredCase> active();

    Optional<StoredCase> get(String caseId, int version);

    /**
     * Admits a reviewed case as a new version (1 if the case is new), with its fixture's hash and a split.
     *
     * @throws IllegalArgumentException if the provenance has no reviewer
     */
    StoredCase admit(EvalCase body, Provenance provenance, Split split);

    /** A hash of the active set's (case id, version) pairs: runs record it, so results name the set they used. */
    String setVersion(List<StoredCase> cases);
}
