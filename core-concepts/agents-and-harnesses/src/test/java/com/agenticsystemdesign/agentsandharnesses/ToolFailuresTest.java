package com.agenticsystemdesign.agentsandharnesses;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.tools.CodeHostFaults;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/**
 * C2, tools (component 6): two kinds of failure, sorted by who can fix them. A mistake the model made (a file that
 * isn't there, arguments that aren't JSON) comes back to it as the call's result, so it can change course; three
 * in a row and the run stops. Weather (the code host answering 503) is the harness's problem: Temporal retries the
 * tool activity with backoff, and the model only ever sees the one result that finally came back.
 */
class ToolFailuresTest extends HarnessTestSupport {

    @Autowired CodeHostFaults codeHost;

    @AfterEach
    void calmCodeHost() {
        codeHost.failNext(0);
    }

    @Test
    void toolErrorsGoBackToTheModelAndAFlakyCodeHostIsRetried() throws Exception {
        model.use(ScriptedModel.script()
                .call("read_file", "{\"path\":\"src/shop/Checkout.java\"}")       // the code host fails 3 times
                .call("read_file", "{\"path\":\"src/shop/Discounts.java\"}")      // no such file
                .call("search_code", "{\"query\":\"rateFor\"}")                   // so it searches
                .garbled("read_file").garbled("read_file").garbled("read_file"));
        codeHost.failNext(3);
        String runId = http().perform(post("/tasks").header("X-User", "tom").header("Idempotency-Key", newTaskId())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"issueId\":\"ISSUE-101\"}"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getHeader("Location")
                .substring("/runs/".length());

        RunOutcome outcome = result(runId);

        // Three garbled calls in a row: the run stops, with what it found so far.
        assertThat(outcome.status()).isEqualTo(RunOutcome.Status.INCOMPLETE);
        assertThat(outcome.summary()).isEqualTo("stopped: REPAIR_LIMIT");
        assertThat(outcome.turns()).isEqualTo(6);
        assertThat(outcome.findings().notes()).contains("read_file src/shop/Checkout.java: 17 lines");

        // The 503s never reached the model: the first read took four attempts, the others one each...
        assertThat(attempts(runId, "ToolRun")).containsExactly(4, 1, 1, 1, 1, 1);
        // ...and the model saw one result for it, the file.
        List<ChatMessage> seen = model.requests(runId).getLast().messages();
        assertThat(results(seen, "call_1_1")).singleElement().asString().contains("public final class Checkout");

        // Its own mistakes it did see, each as its call's result, and it acted on them.
        assertThat(results(seen, "call_2_1")).singleElement().asString()
                .startsWith("Error: No file at 'src/shop/Discounts.java'").contains("Use list_files or search_code");
        assertThat(results(seen, "call_3_1")).singleElement().asString()
                .contains("src/shop/DiscountPolicy.java").contains("rateFor");
        assertThat(results(seen, "call_4_1")).singleElement().asString().startsWith("Error: ");
    }

    private static List<String> results(List<ChatMessage> messages, String callId) {
        return messages.stream().filter(m -> m.role() == ChatMessage.Role.TOOL && callId.equals(m.toolCallId()))
                .map(ChatMessage::content).toList();
    }
}
