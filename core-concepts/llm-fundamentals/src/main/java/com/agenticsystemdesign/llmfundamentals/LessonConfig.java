package com.agenticsystemdesign.llmfundamentals;

import com.agenticsystemdesign.llmfundamentals.agent.RefundAgent;
import com.agenticsystemdesign.llmfundamentals.budget.RunBudget;
import com.agenticsystemdesign.llmfundamentals.checks.LanguageCheck;
import com.agenticsystemdesign.llmfundamentals.conversation.ConversationStore;
import com.agenticsystemdesign.llmfundamentals.conversation.HistoryManager;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelGateway;
import com.agenticsystemdesign.llmfundamentals.policy.PolicyStore;
import com.agenticsystemdesign.llmfundamentals.policy.PrefixCacheDemo;
import com.agenticsystemdesign.llmfundamentals.policy.PromptAssembler;
import com.agenticsystemdesign.llmfundamentals.sampling.SamplingLab;
import com.agenticsystemdesign.llmfundamentals.structured.PlaceExtractor;
import com.agenticsystemdesign.llmfundamentals.structured.StructuredCall;
import com.agenticsystemdesign.llmfundamentals.tokens.KvCacheEstimator;
import jakarta.validation.Validator;
import java.nio.file.Path;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/** The lesson's components, wired in request-path order. The gateway and budget are in ModelConfig. */
@Configuration(proxyBeanMethods = false)
class LessonConfig {

    /** Turns sent word for word in WINDOW mode: the last three exchanges. */
    static final int RECENT_TURNS = 6;

    @Bean
    KvCacheEstimator kvCacheEstimator(AgentProperties props) {
        return new KvCacheEstimator(props.kvProfiles());
    }

    @Bean
    SamplingLab samplingLab(ModelGateway gateway) {
        return new SamplingLab(gateway);
    }

    @Bean
    StructuredCall structuredCall(ModelGateway gateway, Validator validator) {
        return new StructuredCall(gateway, validator);
    }

    @Bean
    PlaceExtractor placeExtractor(StructuredCall structured) {
        return new PlaceExtractor(structured);
    }

    @Bean
    PolicyStore policyStore() {
        return new PolicyStore();
    }

    @Bean
    PromptAssembler promptAssembler(PolicyStore store) {
        return new PromptAssembler(store);
    }

    @Bean
    PrefixCacheDemo prefixCacheDemo(ModelGateway gateway, PolicyStore store) {
        return new PrefixCacheDemo(gateway, store);
    }

    @Bean
    ConversationStore conversationStore() {
        return new ConversationStore();
    }

    @Bean
    HistoryManager historyManager(ModelGateway gateway) {
        return new HistoryManager(gateway, RECENT_TURNS);
    }

    @Bean
    RefundAgent refundAgent(PolicyStore store, PromptAssembler assembler, HistoryManager history,
                            ConversationStore conversations, StructuredCall structured, ModelGateway gateway,
                            RunBudget budget, AgentProperties props) {
        return new RefundAgent(store, assembler, history, conversations, structured, gateway, budget,
                props.demo().today());
    }

    @Bean
    LanguageCheck languageCheck(RefundAgent agent, RunBudget budget, JsonMapper json) {
        return new LanguageCheck(agent, budget, json, Path.of("build", "llm-fundamentals"));
    }
}
