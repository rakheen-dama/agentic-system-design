package com.agenticsystemdesign.humanintheloop.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/** The whole app on the scripted model, Temporal's in-memory server and a real Postgres. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "DESK_TOKEN_BEN=ben-token", "DESK_TOKEN_ANA=ana-token"})
@AutoConfigureMockMvc
@Import({PostgresContainer.class, InMemoryTemporal.class, CrashingExecutor.class})
public abstract class InMemoryDeskTest extends DeskTestBase { }
