package com.agenticsystemdesign.evals.evalset;

/**
 * An admitted case as the store holds it: one immutable version, its fixture's hash, its current split.
 *
 * @param fixtureHash a hash of the fixture and the policy versions in force on its date: two trials compare only
 *                    when they ran in the same world
 */
public record StoredCase(EvalCase body, int version, String fixtureHash, Split split, Provenance provenance) {

    public String caseId() {
        return body.caseId();
    }
}
