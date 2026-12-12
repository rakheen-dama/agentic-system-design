package com.agenticsystemdesign.contextengineering;

import com.agenticsystemdesign.contextengineering.agent.SessionOptions;
import com.agenticsystemdesign.contextengineering.agent.SupportAgent;
import com.agenticsystemdesign.contextengineering.budget.RunBudget;
import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ModelAdapter;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.gateway.ScriptedModel;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords;
import com.agenticsystemdesign.contextengineering.memory.SessionStore;
import com.agenticsystemdesign.contextengineering.policy.ReturnsPortal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/** Shared setup: the scripted model, a real Postgres (Testcontainers), a clean slate before each test. */
@SpringBootTest(properties = "agent.model.provider=scripted")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
public abstract class SpringSmokeTest {

    @Autowired protected SupportAgent agent;
    @Autowired protected ModelAdapter adapter;
    @Autowired protected CaseRecords records;
    @Autowired protected SessionStore sessions;
    @Autowired protected ReturnsPortal portal;
    @Autowired protected RunBudget budget;
    @Autowired protected MockMvc mvc;

    protected ScriptedModel model;

    @BeforeEach
    void cleanSlate() {
        model = (ScriptedModel) adapter;
        model.reset();
        records.clearAll();
        portal.reset();
    }

    protected String open(SessionOptions options) {
        return agent.open("C-1042", options).sessionId();
    }

    protected SupportAgent.Reply say(String session, String text) {
        String run = "run-" + UUID.randomUUID().toString().substring(0, 6);
        budget.open(run, null, null);
        return agent.respond(run, session, text);
    }

    protected static SessionOptions options(SessionOptions.Strategy strategy, SessionOptions.ToolShape tools) {
        return new SessionOptions(strategy, tools, null, null, null, null, null, SessionOptions.CompactionStrategy.NONE,
                null).withDefaults();
    }

    /** The sections of the messages a request carried, in order. */
    protected static List<String> sections(ModelRequest request) {
        return request.messages().stream().map(Message::section).toList();
    }

    protected static String text(ModelRequest request) {
        return String.join("\n", request.messages().stream().map(Message::content).toList());
    }
}
