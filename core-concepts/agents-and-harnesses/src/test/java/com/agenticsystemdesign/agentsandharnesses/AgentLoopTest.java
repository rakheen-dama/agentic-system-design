package com.agenticsystemdesign.agentsandharnesses;

import static com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import io.temporal.api.enums.v1.EventType;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/**
 * C1, the loop (components 1-4): the model is stateless, so every turn the harness sends it the whole conversation;
 * the model asks for tools, the harness runs them and links each result to its call by id. Here tom, a triager,
 * asks why ISSUE-101's total goes negative, and the agent reads its way from Checkout to DiscountPolicy.
 */
class AgentLoopTest extends HarnessTestSupport {

    private static final JsonMapper JSON = JsonMapper.shared();

    @Test
    void theAgentFollowsTheNegativeTotalFromCheckoutToDiscountPolicy() throws Exception {
        model.use(ScriptedModel.script()
                .calls(call("read_file", "{\"path\":\"src/shop/Checkout.java\"}"),
                        call("search_code", "{\"query\":\"rateFor\"}"))               // two reads, one turn
                .call("read_file", "{\"path\":\"src/shop/DiscountPolicy.java\"}")
                .finishes("DiscountPolicy.rateFor returns 10 for SAVE10, not 0.10, so Checkout multiplies the "
                        + "subtotal by 1 - 10 and the total goes negative."));
        MockMvc http = http();
        String key = newTaskId();

        // Intake: one run per submission. The same POST again finds the same run.
        String runId = submit(http, "tom", key).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.runId").value(startsWith("run-tom-" + key + "."))).andReturn().getResponse()
                .getHeader("Location").substring("/runs/".length());
        submit(http, "tom", key).andExpect(status().isAccepted()).andExpect(jsonPath("$.runId").value(runId));

        RunOutcome outcome = result(runId);

        assertThat(outcome.status()).isEqualTo(RunOutcome.Status.DONE);
        assertThat(outcome.summary()).startsWith("investigated: DiscountPolicy.rateFor returns 10");
        assertThat(outcome.turns()).isEqualTo(3);
        assertThat(events(runId, EventType.EVENT_TYPE_WORKFLOW_EXECUTION_STARTED)).hasSize(1);
        http.perform(get("/runs/{id}", runId).header("X-User", "tom")).andExpect(status().isOk())
                .andExpect(jsonPath("$.phase").value("FINISHED"));

        // The model remembers nothing: each request resends the whole conversation so far, and adds to it.
        List<ModelRequest> requests = model.requests(runId);
        assertThat(requests).hasSize(3);
        for (int k = 1; k < requests.size(); k++) {
            List<ChatMessage> before = requests.get(k - 1).messages();
            assertThat(requests.get(k).messages()).startsWith(before.toArray(ChatMessage[]::new))
                    .hasSizeGreaterThan(before.size());
        }

        // Its start (tools, system message, the issue) is byte-identical every turn: what a prompt cache reuses.
        byte[] prefix = prefixBytes(requests.getFirst());
        assertThat(requests).allSatisfy(r -> {
            assertThat(r.stablePrefixMessages()).isEqualTo(2);
            assertThat(prefixBytes(r)).isEqualTo(prefix);
        });

        // Every call is answered by a result carrying its id, right after the turn that made it.
        List<ChatMessage> last = requests.getLast().messages();
        assertThat(answeredIds(last)).containsExactly("call_1_1", "call_1_2", "call_2_1");
        assertThat(resultFor(last, "call_2_1")).contains("\"SAVE10\", new BigDecimal(\"10\")");
        assertThat(resultFor(last, "call_1_2")).contains("src/shop/Checkout.java");   // the search found the caller

        // The two reads of turn 1 ran as parallel activities: one workflow task scheduled both.
        Map<Long, Long> readsPerWorkflowTask = events(runId, EventType.EVENT_TYPE_ACTIVITY_TASK_SCHEDULED).stream()
                .map(e -> e.getActivityTaskScheduledEventAttributes())
                .filter(a -> a.getActivityType().getName().equals("ToolRun"))
                .collect(Collectors.groupingBy(a -> a.getWorkflowTaskCompletedEventId(), java.util.TreeMap::new,
                        Collectors.counting()));
        assertThat(readsPerWorkflowTask.values()).containsExactly(2L, 1L);
    }

    private static ResultActions submit(MockMvc http, String user, String key) throws Exception {
        return http.perform(post("/tasks").header("X-User", user).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content("{\"issueId\":\"ISSUE-101\"}"));
    }

    private static byte[] prefixBytes(ModelRequest request) {
        return JSON.writeValueAsBytes(List.of(request.tools(),
                request.messages().subList(0, request.stablePrefixMessages())));
    }

    /** The ids of the tool results, in order, each checked to follow an assistant message that made that call. */
    private static List<String> answeredIds(List<ChatMessage> messages) {
        List<String> ids = new java.util.ArrayList<>();
        List<String> open = List.of();
        for (ChatMessage message : messages) {
            if (message.role() == ChatMessage.Role.ASSISTANT) {
                assertThat(open).as("every call of the previous turn was answered").isEmpty();
                open = new java.util.ArrayList<>(message.toolCalls().stream().map(ToolCall::id).toList());
            } else if (message.role() == ChatMessage.Role.TOOL) {
                assertThat(open).as("a result answers a call of the turn before it").contains(message.toolCallId());
                open.remove(message.toolCallId());
                ids.add(message.toolCallId());
            }
        }
        return ids;
    }

    private static String resultFor(List<ChatMessage> messages, String callId) {
        return messages.stream().filter(m -> callId.equals(m.toolCallId())).findFirst().orElseThrow().content();
    }
}
