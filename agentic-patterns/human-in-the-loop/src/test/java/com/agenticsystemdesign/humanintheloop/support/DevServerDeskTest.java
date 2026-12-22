package com.agenticsystemdesign.humanintheloop.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/** The same app on a real Temporal server. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "DESK_TOKEN_BEN=ben-token", "DESK_TOKEN_ANA=ana-token"})
@AutoConfigureMockMvc
@Import({PostgresContainer.class, DevServerTemporal.class, CrashingExecutor.class})
public abstract class DevServerDeskTest extends DeskTestBase { }
