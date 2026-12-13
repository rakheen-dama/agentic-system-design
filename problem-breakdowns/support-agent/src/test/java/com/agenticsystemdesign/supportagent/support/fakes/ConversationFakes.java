package com.agenticsystemdesign.supportagent.support.fakes;

import com.agenticsystemdesign.supportagent.commerce.CommerceClient;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Test-only stand-ins for the ports WP-A (Resolution) and WP-B (PolicySearch) build in parallel; deleted at
 * integration, when the conversation tests run against the real beans.
 */
@TestConfiguration(proxyBeanMethods = false)
public class ConversationFakes {

    @Bean
    FakeResolution fakeResolution(CommerceClient commerce, JdbcClient jdbc) {
        return new FakeResolution(commerce, jdbc);
    }

    @Bean
    FakePolicySearch fakePolicySearch(CommerceClient commerce) {
        return new FakePolicySearch(commerce);
    }
}
