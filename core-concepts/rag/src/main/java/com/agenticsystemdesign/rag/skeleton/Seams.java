package com.agenticsystemdesign.rag.skeleton;

import com.agenticsystemdesign.rag.retrieve.QueryPreparer;
import com.agenticsystemdesign.rag.retrieve.Reranker;
import com.agenticsystemdesign.rag.retrieve.Retrieval;
import com.agenticsystemdesign.rag.source.SourceWiki;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Fallback;

/**
 * Placeholders that let each work package build and start the app before the others land. A real bean of the
 * same type replaces each one; the integration package deletes this class.
 */
@Configuration(proxyBeanMethods = false)
class Seams {

    @Bean
    @Fallback
    SourceWiki sourceWikiSeam() {
        return new SourceWiki() {
            @Override
            public java.util.Optional<com.agenticsystemdesign.rag.source.SourceDocument> latest(String docId) {
                throw notBuilt("SourceWiki");
            }

            @Override
            public java.util.List<String> docIds() {
                throw notBuilt("SourceWiki");
            }
        };
    }

    @Bean
    @Fallback
    QueryPreparer queryPreparerSeam() {
        return (runId, question, history, options, stages) -> {
            throw notBuilt("QueryPreparer");
        };
    }

    @Bean
    @Fallback
    Retrieval retrievalSeam() {
        return (scope, query, options, stages) -> {
            throw notBuilt("Retrieval");
        };
    }

    @Bean
    @Fallback
    Reranker rerankerSeam() {
        return new Reranker() {
            @Override
            public String id() {
                return "seam";
            }

            @Override
            public java.util.List<com.agenticsystemdesign.rag.retrieve.Candidate> rerank(
                    String query, java.util.List<com.agenticsystemdesign.rag.retrieve.Candidate> candidates) {
                throw notBuilt("Reranker");
            }
        };
    }

    private static UnsupportedOperationException notBuilt(String what) {
        return new UnsupportedOperationException(what + " is not built yet (work package seam)");
    }
}
