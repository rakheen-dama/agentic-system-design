package com.agenticsystemdesign.codeexecution;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codeexecution.analyst.Analyst;
import com.agenticsystemdesign.codeexecution.analyst.Programs;
import com.agenticsystemdesign.codeexecution.gateway.Message;
import com.agenticsystemdesign.codeexecution.gateway.ModelGateway;
import com.agenticsystemdesign.codeexecution.gateway.ModelRequest;
import com.agenticsystemdesign.codeexecution.gateway.Price;
import com.agenticsystemdesign.codeexecution.gateway.Retry;
import com.agenticsystemdesign.codeexecution.gateway.ScriptedModel;
import com.agenticsystemdesign.codeexecution.naive.ToolLoop;
import com.agenticsystemdesign.codeexecution.rival.Queries;
import com.agenticsystemdesign.codeexecution.rival.QueryTool;
import com.agenticsystemdesign.codeexecution.run.Run;
import com.agenticsystemdesign.codeexecution.sandbox.ScriptedSandbox;
import com.agenticsystemdesign.codeexecution.tools.Door;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Every request, word for word as it was measured: a changed word makes the README's numbers somebody else's. */
class PromptsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JsonNode measured;
    private final ScriptedModel model = new ScriptedModel();
    private final ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), 32_768,
            new Retry(1, Duration.ZERO, Duration.ZERO));
    private final Run run = new Run("run", 1.00, 8);

    PromptsTest() throws Exception {
        try (InputStream in = PromptsTest.class.getResourceAsStream("/prompts.json")) {
            measured = JSON.readTree(in);
        }
    }

    @Test
    void theProgramsRequests() {
        String first = "```python\na = 1\nb = 2\n```";
        model.enqueueReply(first).enqueueReply("No.").enqueueReply("Can't tell: I give up.");
        ScriptedSandbox sandbox = new ScriptedSandbox().then(container -> container.fail("NameError", 2));
        new Analyst(gateway).answer(run, "Who?", new Programs(sandbox, Shop.TOOLS, Door::new));

        assertThat(model.received().getLast().messages()).containsExactly(Message.system(text("/program")),
                Message.user("Ines: Who?"), Message.assistant(first), Message.user(text("/again/program")),
                Message.assistant("No."), Message.user(text("/again/nothing")));
        assertLimits(model.received().getFirst(), 900);
    }

    @Test
    void theQueriesRequests() {
        String first = "```sql\nSELECT 1 FROM nowhere\n```";
        model.enqueueReply(first).enqueueReply("Can't tell: I give up.");
        new Analyst(gateway).answer(run, "Who?", new Queries(new QueryTool(Shop.VAN, Shop.BOOK)));

        assertThat(model.received().getLast().messages()).containsExactly(Message.system(text("/query")),
                Message.user("Ines: Who?"), Message.assistant(first), Message.user(text("/again/query")));
        assertLimits(model.received().getFirst(), 900);
    }

    @Test
    void thePlainVersionsRequests() {
        model.enqueueToolCall("list_deliveries", "{\"first_day\": \"2027-03-02\", \"last_day\": \"2027-03-02\"}")
                .enqueueReply("Nobody.");
        new ToolLoop(gateway, Shop.TOOLS, Door::new).ask(run, "Who?");

        List<Message> talk = model.received().getLast().messages();
        assertThat(talk.subList(0, 2)).containsExactly(Message.system(text("/plain")), Message.user("Ines: Who?"));
        assertThat(talk.getLast().content()).isEqualTo(text("/rows"));
        assertThat((Object) JSON.valueToTree(model.received().getFirst().tools())).isEqualTo(measured.path("tools"));
        assertLimits(model.received().getFirst(), 1200);
    }

    private static void assertLimits(ModelRequest request, int longestReply) {
        assertThat(request.maxOutputTokens()).isEqualTo(longestReply);
        assertThat(request.temperature()).isZero();
        assertThat(request.think()).isFalse();
    }

    private String text(String path) {
        return measured.at(path).asString();
    }
}
