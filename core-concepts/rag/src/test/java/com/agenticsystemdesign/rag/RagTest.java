package com.agenticsystemdesign.rag;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * A test against the whole app and a real ParadeDB: the scripted model, the scripted reranker, and no corpus
 * loaded at startup (each test seeds what it needs). The real in-JVM embedder runs, so meaning-based search is
 * real in every test.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {
        "agent.model.provider=scripted",
        "rag.reranker.provider=scripted",
        "rag.ingest.seed-on-startup=false",
        "spring.docker.compose.enabled=false"
})
@Import(TestcontainersConfiguration.class)
public @interface RagTest { }
