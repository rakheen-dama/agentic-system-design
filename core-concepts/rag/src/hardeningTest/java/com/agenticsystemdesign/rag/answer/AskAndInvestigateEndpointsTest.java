package com.agenticsystemdesign.rag.answer;

import static com.agenticsystemdesign.rag.ScriptedRetrieval.WHAT_MOVES_AN_INVOICE_TO_PAID;
import static com.agenticsystemdesign.rag.ScriptedRetrieval.contextOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.rag.RagTest;
import com.agenticsystemdesign.rag.ScriptedRetrieval;
import com.agenticsystemdesign.rag.ScriptedRetrieval.FixedRetrieval;
import com.agenticsystemdesign.rag.ScriptedRetrieval.VerbatimPreparer;
import com.agenticsystemdesign.rag.access.Directory;
import com.agenticsystemdesign.rag.gateway.ModelAdapter;
import com.agenticsystemdesign.rag.gateway.ScriptedModel;
import com.agenticsystemdesign.rag.investigate.LiveDataLoader;
import com.agenticsystemdesign.rag.retrieve.Turn;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** The HTTP edges: who may ask, whose conversation it is, the event stream, and read_document's ACL in SQL. */
@RagTest
@AutoConfigureMockMvc
@Import(ScriptedRetrieval.class)
class AskAndInvestigateEndpointsTest {

    static final String REPLY = """
            {"evidence":[],"answer":"On the payment.confirmed event [S1].","missing":""}""";

    @Autowired
    MockMvc mvc;

    @Autowired
    ModelAdapter adapter;

    @Autowired
    FixedRetrieval retrieval;

    @Autowired
    VerbatimPreparer preparer;

    @Autowired
    Directory directory;

    @Autowired
    LiveDataLoader liveData;

    @Autowired
    JdbcClient jdbc;

    ScriptedModel model;

    @BeforeEach
    void setUp() {
        model = (ScriptedModel) adapter;
        model.reset();
        retrieval.reset();
        retrieval.respondWith(q -> contextOf(WHAT_MOVES_AN_INVOICE_TO_PAID));
        liveData.load();
        directory.putUser("ana", "Ana", Set.of("engineering", "ledger-oncall", "payments-oncall"));
        directory.putUser("lee", "Lee", Set.of("engineering"));
    }

    @Test
    void anUnknownAskerIsForbiddenAndAConversationIsOnlyItsOwnersHistory() throws Exception {
        mvc.perform(post("/ask").header("X-User", "mallory").contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"How do I roll back the ledger?\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/investigations").param("wait", "true").header("X-User", "mallory")
                .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"Why?\"}"))
                .andExpect(status().isForbidden());

        model.enqueueReply(REPLY);
        String first = mvc.perform(post("/ask").header("X-User", "ana").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"When is an invoice paid?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.citations[0].docId").value("invoice-status"))
                .andReturn().getResponse().getContentAsString();
        String conversation = JsonPath.read(first, "$.conversationId");

        // Lee can't read Ana's conversation, or tell it exists.
        mvc.perform(post("/ask").header("X-User", "lee").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conversationId\":\"" + conversation + "\",\"question\":\"And then?\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/ask").header("X-User", "ana").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conversationId\":\"conv-made-up\",\"question\":\"And then?\"}"))
                .andExpect(status().isNotFound());

        // Ana's follow-up is prepared with the history the server stored, not one the client sent.
        model.enqueueReply(REPLY);
        mvc.perform(post("/ask").header("X-User", "ana").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conversationId\":\"" + conversation + "\",\"question\":\"And if it never comes?\"}"))
                .andExpect(status().isOk());
        assertThat(preparer.histories().getLast()).extracting(Turn::role)
                .containsExactly(Turn.Role.USER, Turn.Role.ASSISTANT);
        assertThat(preparer.histories().getLast().getLast().text()).isEqualTo("On the payment.confirmed event [S1].");
    }

    @Test
    void anInvestigationStreamsItsProgressAndThenItsResult() throws Exception {
        model.enqueueToolCall("get_deploy_status", "{\"service\":\"ledger\"}");
        model.enqueueReply("The latest ledger deploy failed its health checks [D1].");

        MvcResult started = mvc.perform(post("/investigations").header("X-User", "lee")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"Is the ledger healthy?\"}"))
                .andExpect(request().asyncStarted()).andReturn();
        started.getAsyncResult(10_000);
        String stream = started.getResponse().getContentAsString(StandardCharsets.UTF_8); // SSE is UTF-8

        assertThat(stream).contains("event:step", "event:tool-call", "Checking recent deploys of ledger…",
                "event:tool-result", "event:answer", "event:result", "\"outcome\":\"ANSWERED\"");
        assertThat(stream.indexOf("event:tool-call")).isLessThan(stream.indexOf("event:result"));

        model.enqueueReply("Nothing to check.");
        mvc.perform(post("/investigations").param("wait", "true").header("X-User", "lee")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"Anything?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("ANSWERED"))
                .andExpect(jsonPath("$.events[0].type").value("step"));
    }

    @Test
    void readDocumentReturnsOnlyWhatTheAskerMayReadAndCutsItToTheResultCap() throws Exception {
        long build = jdbc.sql("INSERT INTO builds (doc_id, revision, content_hash) VALUES ('ledger-rollback', 4, "
                + "'h') RETURNING build_id").query(Long.class).single();
        jdbc.sql("DELETE FROM documents WHERE doc_id = 'ledger-rollback'").update();
        jdbc.sql("INSERT INTO documents (doc_id, indexed_revision, build_id, content_hash, title, kind) "
                + "VALUES ('ledger-rollback', 4, ?, 'h', 'Ledger deploy rollback', 'runbook')").param(build).update();
        jdbc.sql("INSERT INTO doc_acl (doc_id, group_name) VALUES ('ledger-rollback', 'ledger-oncall')").update();
        for (int i = 0; i < 6; i++) {
            jdbc.sql("INSERT INTO parents (build_id, scheme, ordinal, heading, text, tokens) "
                    + "VALUES (?, 'structured', ?, ?, ?, 200)").params(build, i, "Section " + i,
                    "Never pass --skip-drain while a schema migration is pending. ".repeat(20)).update();
        }
        for (String user : List.of("ana", "lee")) {
            model.enqueueToolCall("read_document", "{\"doc_id\":\"ledger-rollback\"}");
            model.enqueueReply("Done.");
            mvc.perform(post("/investigations").param("wait", "true").header("X-User", user)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"Rollback steps?\"}"))
                    .andExpect(status().isOk());
        }
        String forAna = model.received().get(1).messages().getLast().content();
        String forLee = model.received().get(3).messages().getLast().content();
        assertThat(forAna).startsWith("<source label=\"S1\" doc=\"ledger-rollback\"")
                .contains("## Section 0", "Never pass --skip-drain")
                .containsPattern("\\[\\.\\.\\. \\d+ of \\d+ lines left out");
        // Not in ledger-oncall: the same answer as for a document that doesn't exist.
        assertThat(forLee).isEqualTo("No document 'ledger-rollback' that the person asking can read.");
    }
}
