package com.agenticsystemdesign.evals;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * A test against the whole app and a real Postgres, with every model (agent and judge) scripted and nothing
 * seeded at startup: each test seeds what it needs.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {
        "agent.model.provider=scripted",
        "evals.seed-on-startup=false",
        "spring.docker.compose.enabled=false"
})
@Import(TestcontainersConfiguration.class)
public @interface EvalsTest { }
