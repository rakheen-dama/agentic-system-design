package com.agenticsystemdesign.codereviewbot.evals;

import java.util.Set;

/**
 * A pull request and what a person knows about it.
 *
 * @param bug        the bug it introduces, or null if it introduces none
 * @param falseAlarm a claim someone has already shown to be wrong, or null
 */
public record BenchmarkCase(String id, String split, String repo, String baseSha, String headSha, Claim bug,
                            Claim falseAlarm) {

    /**
     * @param path    the changed file that causes it
     * @param showsIn where the failure can be seen: a finding has to cite at least one of these
     */
    public record Claim(String path, Set<String> showsIn) { }
}
