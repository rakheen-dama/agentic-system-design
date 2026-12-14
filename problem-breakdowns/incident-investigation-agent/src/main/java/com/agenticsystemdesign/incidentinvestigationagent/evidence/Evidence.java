package com.agenticsystemdesign.incidentinvestigationagent.evidence;

import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

/** A stored piece of evidence: numbered per investigation, never changed. */
public record Evidence(String investigationId, int seq, String author, String tool, String source, String queryJson,
                      Instant rangeStart, Instant rangeEnd, String headline, String body, String link,
                      boolean truncated, boolean unavailable, Instant createdAt) {

    /** How the model and responders cite it: {@code ev-7}. */
    public String ref() {
        return ref(seq);
    }

    public static String ref(int seq) {
        return "ev-" + seq;
    }

    /** As the model must write it in a call's arguments: {@code "ev-7"}. */
    public static String quoted(int seq) {
        return "\"" + ref(seq) + "\"";
    }

    /** {@code "ev-3", "ev-7"} */
    public static String quoted(List<Integer> seqs) {
        return seqs.stream().map(Evidence::quoted).collect(Collectors.joining(", "));
    }

    /** The seq in {@code ev-7} or {@code "ev-7"}, or -1 if it isn't one. */
    public static int parseRef(String ref) {
        if (ref == null) {
            return -1;
        }
        String r = ref.strip().replace("\"", "");
        if (!r.startsWith("ev-")) {
            return -1;
        }
        try {
            return Integer.parseInt(r.substring(3));
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
