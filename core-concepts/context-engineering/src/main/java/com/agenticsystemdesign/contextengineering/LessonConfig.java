package com.agenticsystemdesign.contextengineering;

import com.agenticsystemdesign.contextengineering.agent.DecisionDemo;
import com.agenticsystemdesign.contextengineering.agent.SupportAgent;
import com.agenticsystemdesign.contextengineering.agent.ToolLoop;
import com.agenticsystemdesign.contextengineering.budget.PriceTable;
import com.agenticsystemdesign.contextengineering.budget.RunBudget;
import com.agenticsystemdesign.contextengineering.checks.ContextChecks;
import com.agenticsystemdesign.contextengineering.compaction.Compactor;
import com.agenticsystemdesign.contextengineering.compaction.SurvivalCheck;
import com.agenticsystemdesign.contextengineering.context.CacheLab;
import com.agenticsystemdesign.contextengineering.context.ContextAssembler;
import com.agenticsystemdesign.contextengineering.context.ResultLimiter;
import com.agenticsystemdesign.contextengineering.gateway.ModelGateway;
import com.agenticsystemdesign.contextengineering.memory.CaseNoteWriter;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords;
import com.agenticsystemdesign.contextengineering.memory.SessionStore;
import com.agenticsystemdesign.contextengineering.policy.EligibilityCheck;
import com.agenticsystemdesign.contextengineering.policy.ReturnsPortal;
import com.agenticsystemdesign.contextengineering.store.Store;
import com.agenticsystemdesign.contextengineering.subagent.WarrantyInvestigator;
import com.agenticsystemdesign.contextengineering.tools.SupportTools;
import com.agenticsystemdesign.contextengineering.tools.ToolRegistry;
import java.nio.file.Path;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/** The lesson's components, wired in request-path order. The gateway, budget and ledger are in ModelConfig. */
@Configuration(proxyBeanMethods = false)
class LessonConfig {

    @Bean
    Store store(AgentProperties props) {
        return new Store(props.demo().today());
    }

    @Bean
    EligibilityCheck eligibilityCheck(Store store) {
        return new EligibilityCheck(store);
    }

    @Bean
    ReturnsPortal returnsPortal() {
        return new ReturnsPortal();
    }

    @Bean
    SessionStore sessionStore(JdbcClient jdbc, JsonMapper json) {
        return new SessionStore(jdbc, json);
    }

    @Bean
    CaseRecords caseRecords(JdbcClient jdbc) {
        return new CaseRecords(jdbc);
    }

    @Bean
    ResultLimiter resultLimiter(CaseRecords records, AgentProperties props) {
        return new ResultLimiter(records, props.context().toolResultMaxTokens());
    }

    @Bean
    SupportTools supportTools(Store store, EligibilityCheck eligibility, CaseRecords records, SessionStore sessions,
                              ReturnsPortal portal) {
        return new SupportTools(store, eligibility, records, sessions, portal);
    }

    @Bean
    ToolLoop toolLoop(ModelGateway gateway, AgentProperties props) {
        return new ToolLoop(gateway, props.context().repairLimit());
    }

    @Bean
    WarrantyInvestigator warrantyInvestigator(ModelGateway gateway, ToolLoop loop, Store store, CaseRecords records,
                                              JsonMapper json) {
        return new WarrantyInvestigator(gateway, loop, store, records, json);
    }

    @Bean
    ToolRegistry toolRegistry(SupportTools tools, Store store, SessionStore sessions, WarrantyInvestigator investigator) {
        return new ToolRegistry(tools, store, sessions, investigator);
    }

    @Bean
    ContextAssembler contextAssembler(Store store, EligibilityCheck eligibility, CaseRecords records,
                                      SessionStore sessions, ToolRegistry registry, ReturnsPortal portal) {
        return new ContextAssembler(store, eligibility, records, sessions, registry, portal);
    }

    @Bean
    SurvivalCheck survivalCheck(CaseRecords records) {
        return new SurvivalCheck(records);
    }

    @Bean
    Compactor compactor(ModelGateway gateway, ContextAssembler assembler, SessionStore sessions, CaseRecords records,
                        Store store, EligibilityCheck eligibility, ReturnsPortal portal, SurvivalCheck survival,
                        JsonMapper json) {
        return new Compactor(gateway, assembler, sessions, records, store, eligibility, portal, survival, json);
    }

    @Bean
    CaseNoteWriter caseNoteWriter(ModelGateway gateway, SessionStore sessions, CaseRecords records, JsonMapper json) {
        return new CaseNoteWriter(gateway, sessions, records, json);
    }

    @Bean
    SupportAgent supportAgent(ModelGateway gateway, ToolLoop loop, ToolRegistry registry, ContextAssembler assembler,
                              Compactor compactor, ResultLimiter limiter, SessionStore sessions, CaseRecords records,
                              CaseNoteWriter notes, Store store, RunBudget budget, AgentProperties props) {
        return new SupportAgent(gateway, loop, registry, assembler, compactor, limiter, sessions, records, notes,
                store, budget, props.context());
    }

    @Bean
    DecisionDemo decisionDemo(ModelGateway gateway, Store store, EligibilityCheck eligibility, JsonMapper json) {
        return new DecisionDemo(gateway, store, eligibility, json);
    }

    @Bean
    CacheLab cacheLab(ModelGateway gateway, Store store, PriceTable prices) {
        return new CacheLab(gateway, store, prices);
    }

    @Bean
    ContextChecks contextChecks(ModelGateway gateway, RunBudget budget, Store store, JsonMapper json) {
        return new ContextChecks(gateway, budget, store, json, Path.of("build", "context-engineering"));
    }
}
