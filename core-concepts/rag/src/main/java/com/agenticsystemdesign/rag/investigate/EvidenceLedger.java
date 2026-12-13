package com.agenticsystemdesign.rag.investigate;

import com.agenticsystemdesign.rag.answer.Answer.Citation;
import com.agenticsystemdesign.rag.answer.Source;
import com.agenticsystemdesign.rag.retrieve.Passage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Every source an investigation has shown the model, under a label unique across the whole investigation:
 * passages are S1, S2... (each search's own S1 is renamed), live-data results D1, D2.... The final answer is
 * resolved against this ledger, so a label the run never produced can't become a citation. A passage found again
 * by a later search keeps its first label and isn't sent twice.
 */
final class EvidenceLedger {

    /** A passage as filed: its investigation-wide label, and whether the model has seen it already. */
    record Filed(Passage passage, boolean seenBefore) { }

    private final List<Source> sources = new ArrayList<>();
    private final Map<String, String> passageLabels = new HashMap<>();
    private int passages;
    private int data;

    Filed file(Passage p) {
        String key = p.docId() + "@" + p.buildId() + "\n" + p.text(); // the same text of the same build
        String existing = passageLabels.get(key);
        String label = existing != null ? existing : "S" + ++passages;
        Passage relabelled = new Passage(label, p.docId(), p.revision(), p.buildId(), p.parentOrdinal(), p.title(),
                p.heading(), p.text(), p.tokens(), p.matchedChunkIds());
        if (existing == null) {
            passageLabels.put(key, label);
            sources.add(Source.of(relabelled));
        }
        return new Filed(relabelled, existing != null);
    }

    /** A whole document read in one go: one label, cited as the document at its live revision. */
    String fileDocument(String docId, long revision, String title, String text) {
        String label = "S" + ++passages;
        sources.add(new Source(new Citation(label, docId, revision, title, "(whole document)"), text));
        return label;
    }

    /** A live-data result. {@code sourceId} names the system and the record, e.g. "payments/INV-88412". */
    String fileData(String sourceId, String title, String text) {
        String label = "D" + ++data;
        sources.add(new Source(new Citation(label, "live:" + sourceId, 0, title, "live data"), text));
        return label;
    }

    List<Source> sources() {
        return List.copyOf(sources);
    }
}
