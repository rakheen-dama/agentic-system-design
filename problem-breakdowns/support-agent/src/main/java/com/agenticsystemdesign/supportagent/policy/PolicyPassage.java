package com.agenticsystemdesign.supportagent.policy;

import java.util.List;

/**
 * A passage returned by policy search, with what the model needs to cite it.
 *
 * @param matchedBy which search paths found it: {@code text} (full text), {@code vector} (embeddings), or both
 */
public record PolicyPassage(String passageId, String policyId, int version, String title, String heading, String text,
                            double score, List<String> matchedBy) { }
