package com.agenticsystemdesign.codereviewbot.snapshot;

import com.agenticsystemdesign.codereviewbot.AgentProperties;
import java.nio.file.Path;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class SnapshotConfig {

    @Bean
    GitRepositories gitRepositories(AgentProperties properties) {
        return new GitRepositories(Path.of(properties.github().repositories()));
    }
}
