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
    void the_parent_sees_the_findings_not_the_files() {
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

    @Test
    @Timeout(value = 90, unit = TimeUnit.SECONDS)
    void four_subagents_at_once_each_reading_two_files_do_not_deadlock() {
        String id = newTask("ISSUE-103", "ana");
        // The parent asks 4 questions in one turn (max-parallel is 4): every permit is held by an investigate call.
        model.enqueueCalls("investigate", j("{'question':'q1'}"), "investigate", j("{'question':'q2'}"),
                "investigate", j("{'question':'q3'}"), "investigate", j("{'question':'q4'}"));
        model.respondWith(r -> {
            if (r.purpose().equals("turn")) {
                return ScriptedModel.reply("done");
            }
            boolean answered = r.messages().getLast().role() == Message.Role.TOOL;
            return answered
                    ? ScriptedModel.toolCalls(ScriptedModel.call("report_findings", j("{'findings':['ok']}")))
                    : ScriptedModel.toolCalls(ScriptedModel.call("read_file", j("{'path':'src/shop/Money.java'}")),
                            ScriptedModel.call("read_file", j("{'path':'src/shop/Receipt.java'}")));
        });

        run(id);

        assertThat(toolResults(model.received().getLast(), "investigate")).hasSize(4)
                .allMatch(r -> r.contains("- ok"));
    }

    @Test
    void a_subagent_stops_at_the_run_s_hard_deadline() {
        String id = newTask("ISSUE-103", "ana", new TaskIntake.Limits(null, null, 3, null));
        model.enqueueCalls("investigate", j("{'question':'Who calls Money.format?'}"));
        model.respondWith(r -> {
            try {
                Thread.sleep(r.purpose().equals("subagent") ? 10_000 : 0);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return ScriptedModel.reply("late");
        });

        long start = System.currentTimeMillis();
        run(id);

        assertThat(System.currentTimeMillis() - start).isLessThan(8000);
        assertThat(task(id).stopReason()).startsWith("hard deadline reached");
        assertThat(String.join("\n", runLog.messages(id).stream().map(Message::content).toList()))
                .contains("The helper stopped at the run's hard deadline");
    }
}
