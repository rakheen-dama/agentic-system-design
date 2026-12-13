package com.agenticsystemdesign.rag.ingest;

import com.agenticsystemdesign.rag.RagProperties;
import com.agenticsystemdesign.rag.embed.Embedder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The two chunkers are pure classes; this gives them the embedder's token counter and the configured sizes. */
@Configuration(proxyBeanMethods = false)
class IngestConfig {

    @Bean
    StructureAwareChunker structureAwareChunker(Embedder embedder, RagProperties props) {
        var p = props.ingest();
        return new StructureAwareChunker(embedder::countTokens, p.childMaxTokens(), p.parentMaxTokens());
    }

    @Bean
    FixedSizeChunker fixedSizeChunker(Embedder embedder, RagProperties props) {
        var p = props.ingest();
        return new FixedSizeChunker(embedder::countTokens, p.fixedTokens(), p.fixedOverlap());
    }
}
