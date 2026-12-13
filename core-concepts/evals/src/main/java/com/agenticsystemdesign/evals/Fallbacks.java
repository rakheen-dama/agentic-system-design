package com.agenticsystemdesign.evals;

import com.agenticsystemdesign.evals.agent.SupportAgent;
import com.agenticsystemdesign.evals.calibrate.JudgeTrust;
import com.agenticsystemdesign.evals.evalset.CaseStore;
import com.agenticsystemdesign.evals.grade.Judge;
import com.agenticsystemdesign.evals.run.TrialStore;
import com.agenticsystemdesign.evals.shop.PolicyLibrary;
import com.agenticsystemdesign.evals.shop.Worlds;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Fallback;

/**
 * Placeholders while the work packages are built in parallel: each seam has a bean that fails when used, so every
 * package's tests can start the app before the others exist. A real bean wins over a {@code @Fallback} one.
 * Deleted at integration (WP7).
 */
@Configuration(proxyBeanMethods = false)
class Fallbacks {

    private static UnsupportedOperationException notYet(String what) {
        return new UnsupportedOperationException(what + " is not built yet");
    }

    @Bean
    @Fallback
    SupportAgent fallbackSupportAgent() {
        return (request, world, version) -> {
            throw notYet("SupportAgent (WP2)");
        };
    }

    @Bean
    @Fallback
    Worlds fallbackWorlds() {
        return new Worlds() {
            @Override
            public com.agenticsystemdesign.evals.shop.World fixture(com.agenticsystemdesign.evals.evalset.Fixture f) {
                throw notYet("Worlds (WP2)");
            }

            @Override
            public com.agenticsystemdesign.evals.shop.World live(String conversationId) {
                throw notYet("Worlds (WP2)");
            }

            @Override
            public com.agenticsystemdesign.evals.shop.World shadow(String conversationId, String versionId) {
                throw notYet("Worlds (WP2)");
            }

            @Override
            public com.agenticsystemdesign.evals.shop.World shadow(String conversationId, String versionId,
                    java.util.List<com.agenticsystemdesign.evals.shop.Order> orders, java.time.LocalDate asOf) {
                throw notYet("Worlds (WP2)");
            }
        };
    }

    @Bean
    @Fallback
    PolicyLibrary fallbackPolicyLibrary() {
        return () -> {
            throw notYet("PolicyLibrary (WP2)");
        };
    }

    @Bean
    @Fallback
    CaseStore fallbackCaseStore() {
        return new CaseStore() {
            @Override
            public java.util.List<com.agenticsystemdesign.evals.evalset.StoredCase> active() {
                throw notYet("CaseStore (WP3)");
            }

            @Override
            public java.util.Optional<com.agenticsystemdesign.evals.evalset.StoredCase> get(String id, int v) {
                throw notYet("CaseStore (WP3)");
            }

            @Override
            public com.agenticsystemdesign.evals.evalset.StoredCase admit(
                    com.agenticsystemdesign.evals.evalset.EvalCase body,
                    com.agenticsystemdesign.evals.evalset.Provenance p,
                    com.agenticsystemdesign.evals.evalset.Split s) {
                throw notYet("CaseStore (WP3)");
            }

            @Override
            public String setVersion(java.util.List<com.agenticsystemdesign.evals.evalset.StoredCase> cases) {
                throw notYet("CaseStore (WP3)");
            }
        };
    }

    @Bean
    @Fallback
    Judge fallbackJudge() {
        return new Judge() {
            @Override
            public com.agenticsystemdesign.evals.grade.JudgeVersion current() {
                throw notYet("Judge (WP4)");
            }

            @Override
            public Vote vote(com.agenticsystemdesign.evals.grade.GradingInput input,
                             com.agenticsystemdesign.evals.grade.JudgeVersion version, String runId) {
                throw notYet("Judge (WP4)");
            }

            @Override
            public java.util.List<com.agenticsystemdesign.evals.grade.CheckResult> decide(
                    java.util.List<Vote> votes, com.agenticsystemdesign.evals.grade.JudgeVersion version) {
                throw notYet("Judge (WP4)");
            }
        };
    }

    @Bean
    @Fallback
    JudgeTrust fallbackJudgeTrust() {
        return (judgeVersionId, check) -> {
            throw notYet("JudgeTrust (WP4)");
        };
    }

    @Bean
    @Fallback
    TrialStore fallbackTrialStore() {
        return runId -> {
            throw notYet("TrialStore (WP3)");
        };
    }
}
