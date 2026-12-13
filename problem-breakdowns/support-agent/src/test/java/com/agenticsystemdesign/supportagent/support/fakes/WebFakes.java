package com.agenticsystemdesign.supportagent.support.fakes;

import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.CaseStore;
import com.agenticsystemdesign.supportagent.cases.EvidenceStore;
import com.agenticsystemdesign.supportagent.conversation.CaseCommands;
import com.agenticsystemdesign.supportagent.resolution.Resolution;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.json.JsonMapper;

/** Test-only stand-in until WP-C/WP-A are integrated: the two ports the web layer calls that other packages build. */
@TestConfiguration(proxyBeanMethods = false)
public class WebFakes {

    @Bean
    CaseCommands fakeCaseCommands(CaseStore cases, CaseEventLog log, EvidenceStore evidence, JsonMapper json) {
        return new FakeCaseCommands(cases, log, evidence, json);
    }

    @Bean
    Resolution fakeResolution() {
        return new FakeResolution();
    }
}
