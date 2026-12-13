package com.agenticsystemdesign.rag.evals;

import com.agenticsystemdesign.rag.ingest.Scheme;
import com.agenticsystemdesign.rag.retrieve.SearchOptions;
import com.agenticsystemdesign.rag.retrieve.SearchOptions.Enrichment;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * One way of retrieving, as a change to the production defaults. Comparing them on the same questions is how the
 * lesson says to decide which techniques to keep.
 */
public record Strategy(String name, UnaryOperator<SearchOptions> change) {

    public SearchOptions options(SearchOptions defaults) {
        return change.apply(defaults).withRewrite(false); // follow-ups use the eval set's standalone rewrite
    }

    /** The baseline first, then one technique added at a time, then the production path with one piece removed. */
    public static List<Strategy> standard() {
        return List.of(
                new Strategy("keyword only", o -> o.withSearches(true, false).withRerank(false)),
                new Strategy("vector only", o -> o.withSearches(false, true).withRerank(false)),
                new Strategy("hybrid (RRF)", o -> o.withRerank(false)),
                new Strategy("hybrid + rerank", o -> o),
                new Strategy("  ...with fixed-size chunks", o -> o.withScheme(Scheme.FIXED)),
                new Strategy("  ...without parent sections", o -> o.withExpandParents(false)),
                new Strategy("  ...without document context", o -> o.withEnrichment(Enrichment.NONE)));
    }
}
