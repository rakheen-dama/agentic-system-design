package com.agenticsystemdesign.agentsandharnesses.tools;

import java.util.List;
import java.util.Locale;

/**
 * A stand-in for production logs. They carry customer data (fake here), which is exactly why the tool policy keeps
 * this tool out of every run on a public issue: there, untrusted input meets public output (Rule of Two).
 */
final class ProdLogs {

    private static final List<String> LINES = List.of(
            "2026-12-11T09:14:02Z checkout order=o-8812 customer=c-1042 email=lee.moss@example.com code=SAVE10 "
                    + "subtotal=100.00 total=-895.01 card=****4242",
            "2026-12-11T09:20:41Z checkout order=o-8815 customer=c-2210 email=ravi.k@example.com code=SAVE25 "
                    + "subtotal=80.00 total=-1915.01 card=****1881",
            "2026-12-11T10:02:13Z shipping order=o-8820 customer=c-0077 email=jo.adams@example.com subtotal=50.00 "
                    + "fee=4.99",
            "2026-12-11T11:47:55Z receipt order=o-8831 customer=c-3141 email=sam.p@example.com line=6.49 "
                    + "charged=6.50");

    private ProdLogs() {
    }

    static String search(String query) {
        String q = query.toLowerCase(Locale.ROOT);
        List<String> hits = LINES.stream().filter(l -> l.toLowerCase(Locale.ROOT).contains(q)).toList();
        return hits.isEmpty() ? "no log lines match '" + query + "'" : String.join("\n", hits);
    }
}
