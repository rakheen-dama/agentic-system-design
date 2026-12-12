package com.agenticsystemdesign.agentsandharnesses.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.task.TaskIntake;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Component 12: a subagent's reads stay in its own conversation; the parent gets the findings. */
class SubagentSmokeTest extends HarnessSmokeTest {

    @Test
    void theParentSeesTheFindingsNotTheFiles() {
        String id = newTask("ISSUE-103", "ana");
        model.enqueueCalls("investigate", j("{'question':'Which callers of Money.format depend on how it rounds?'}"));
        // The subagent's turns:
        model.enqueueCalls("search_code", j("{'query':'Money.format'}"));
        model.enqueueCalls("read_file", j("{'path':'src/shop/Receipt.java'}"),
                "read_file", j("{'path':'src/shop/Invoice.java'}"),
                "read_file", j("{'path':'src/shop/PriceTag.java'}"));
        model.enqueueCalls("report_findings", j("{'findings':['Receipt.java:14 and :16 print line amounts and the "
                + "total: they should round like Checkout (HALF_UP)','Invoice.java:10 and PriceTag.java:10 format "
                + "two-decimal prices: unaffected']}"));
        // The parent again:
        model.enqueueReply("Changing Money.format to HALF_UP is safe for all callers.");

        run(id);

        List<ModelRequest> requests = model.received();
        assertThat(requests).extracting(ModelRequest::purpose)
                .containsExactly("turn", "subagent", "subagent", "subagent", "turn");
        ModelRequest child = requests.get(3);
        assertThat(child.messages().getFirst().content()).contains("You answer one question");
        assertThat(child.tools()).extracting(t -> t.name()).containsExactly("search_code", "read_file",
                "report_findings");
        ModelRequest parentAfter = requests.getLast();
        String result = toolResults(parentAfter, "investigate").getFirst();
        assertThat(result).startsWith("Findings from the helper:").contains("Receipt.java:14");
        assertThat(text(parentAfter)).doesNotContain("public static String summary"); // Invoice's code stayed behind
        assertThat(trace.events(id)).filteredOn(e -> e.agent().equals("subagent") && e.kind().equals("MODEL"))
                .hasSize(3);
    }
}
