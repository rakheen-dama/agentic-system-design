package com.agenticsystemdesign.workflows.parallel;

import com.agenticsystemdesign.workflows.P;
import com.agenticsystemdesign.workflows.metered.Run;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** LiveReview documented|ours times */
public class LiveReview {
    public static void main(String[] a) throws Exception {
        String contract = Files.readString(Path.of("contract.md")); List<Section> sections = Section.of(contract); Map<String, Integer> found = new TreeMap<>(); long read = 0, written = 0;
        for (int i = 0; i < Integer.parseInt(a[1]); i++) {
            Run run = P.run(); var m = P.model(run); String said; long t = System.nanoTime();
            if (a[0].equals("ours")) { var r = ReviewGraph.run(m, contract); said = r.findings().stream().map(SectionResult.Finding::clause).toList() + " missing " + r.notReviewed(); }
            else try (var three = Executors.newFixedThreadPool(3)) { said = DocumentedReview.build(m.as("reviewer", 400, a.length > 2 ? null : 0.0), three).all(sections, Section.preamble(contract)).stream().flatMap(r -> r.findings().stream()).map(SectionResult.Finding::clause).toList().toString(); }
            found.merge(said, 1, Integer::sum); read += P.sum(run, "input", null); written += P.sum(run, "output", null);
            System.out.println("  " + said + "  " + P.bill(run) + ", elapsed " + (System.nanoTime() - t) / 1_000_000 + " ms");
        }
        System.out.println("TOTAL " + String.join(" ", a) + ": " + found + "; read " + read + ", wrote " + written);
    }
}
