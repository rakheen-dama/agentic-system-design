package com.agenticsystemdesign.parallelization;

import com.agenticsystemdesign.parallelization.demo.HangingServer;
import com.agenticsystemdesign.parallelization.fanout.BranchFailures;
import com.agenticsystemdesign.parallelization.fanout.FanOut;
import com.agenticsystemdesign.parallelization.fanout.Limits;
import com.agenticsystemdesign.parallelization.review.Contract;
import com.agenticsystemdesign.parallelization.review.Fixtures;
import com.agenticsystemdesign.parallelization.review.NaiveReview;
import com.agenticsystemdesign.parallelization.review.ReviewAggregator;
import com.agenticsystemdesign.parallelization.review.ReviewService;
import com.agenticsystemdesign.parallelization.review.SectionReviewer;
import com.agenticsystemdesign.parallelization.review.SectionSplitter;
import com.agenticsystemdesign.parallelization.vote.Question;
import com.agenticsystemdesign.parallelization.vote.Voter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/** Puts the module's plain classes together. None of them knows Spring. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ParallelizationProperties.class)
class ParallelizationConfig {

    @Bean
    Contract contract() {
        return SectionSplitter.split(Fixtures.contractText());
    }

    @Bean
    Question question(Contract contract, JsonMapper json) {
        return Fixtures.question(contract, json);
    }

    @Bean
    FanOut fanOut() {
        return new FanOut(BranchFailures::classify);
    }

    @Bean
    Limits limits(ParallelizationProperties settings) {
        ParallelizationProperties.FanOut fanOut = settings.fanOut();
        return new Limits(fanOut.slots(), fanOut.branchDeadline(), fanOut.groupDeadline());
    }

    @Bean
    SectionReviewer sectionReviewer(JsonMapper json) {
        return new SectionReviewer(json);
    }

    @Bean
    ReviewService reviewService(Contract contract, SectionReviewer reviewer, FanOut fanOut,
                                ParallelizationProperties settings) {
        return new ReviewService(contract, reviewer, fanOut,
                new ReviewAggregator(settings.review().minimumSections()));
    }

    @Bean
    NaiveReview naiveReview(Contract contract, SectionReviewer reviewer, Limits limits) {
        return new NaiveReview(contract, reviewer, limits.branch());
    }

    @Bean
    Voter voter(JsonMapper json) {
        return new Voter(json);
    }

    /** Only here when faults are allowed. Without it, {@code RequestSetup} refuses them. */
    @Bean
    @ConditionalOnBooleanProperty("agent.demo.faults")
    HangingServer hangingServer() {
        return new HangingServer();
    }
}
