package com.agenticsystemdesign.rag.retrieve;

import com.agenticsystemdesign.rag.RagProperties;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Picks the reranker named by {@code rag.reranker.provider}. A missing model file fails here, at startup. */
@Configuration(proxyBeanMethods = false)
class RerankerConfig {

    @Bean
    Reranker reranker(RagProperties props) {
        return switch (props.reranker().provider()) {
            case "scripted" -> new ScriptedReranker();
            case "cross-encoder" -> new CrossEncoderReranker(props.reranker().modelDir());
            case "none" -> new KeepOrder();
            default -> throw new IllegalStateException("rag.reranker.provider must be scripted, cross-encoder or"
                    + " none, not " + props.reranker().provider());
        };
    }

    /** No reranker: the fused order goes straight to the cutoff (the demo's "rerank off" baseline). */
    static final class KeepOrder implements Reranker {

        @Override
        public String id() {
            return "none";
        }

        @Override
        public List<Candidate> rerank(String query, List<Candidate> candidates) {
            return candidates;
        }
    }
}
