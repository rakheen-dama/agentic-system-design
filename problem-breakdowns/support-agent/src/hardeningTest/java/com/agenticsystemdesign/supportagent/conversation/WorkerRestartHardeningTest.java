package com.agenticsystemdesign.supportagent.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.supportagent.commerce.CommerceFaults;
import com.agenticsystemdesign.supportagent.gateway.Message;
import com.agenticsystemdesign.supportagent.gateway.ScriptedModel;
import com.agenticsystemdesign.supportagent.resolution.ActionStatus;
import com.agenticsystemdesign.supportagent.resolution.ActionView;
import com.agenticsystemdesign.supportagent.resolution.Resolution;
import com.agenticsystemdesign.supportagent.support.DevServerTemporal;
import com.agenticsystemdesign.supportagent.support.PostgresContainer;
import com.agenticsystemdesign.supportagent.temporal.Workers;
import com.agenticsystemdesign.supportagent.world.World;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Deep dive 3 on a real Temporal server: the worker dies after commerce committed the refund and before anyone
 * recorded the answer. A new worker resumes the case from its history, submits again with the same idempotency key,
 * and commerce returns the first operation: one refund. (The in-memory test server can't move a dead worker's tasks,
 * so this runs on the dev server in a container, in real time: about 40 s, the activity's start-to-close timeout.)
 */
@SpringBootTest(properties = "agent.model.provider=scripted")
@Import({PostgresContainer.class, DevServerTemporal.class})
class WorkerRestartHardeningTest {

    private static final Pattern CHECK_ID = Pattern.compile("\"refund_check_id\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired CaseCommands commands;
    @Autowired ScriptedModel model;
    @Autowired Workers workers;
    @Autowired CommerceFaults faults;
    @Autowired World world;
    @Autowired Resolution resolution;
    @Autowired JdbcClient jdbc;

    @AfterEach
    void cleanUp() {
        faults.clear();
        if (!workers.isRunning()) {
            workers.start();
        }
    }

    @Test
    void aWorkerThatDiesAfterCommerceCommittedRefundsOnceWhenANewWorkerResumes() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String customer = "cust-" + suffix;
        world.installCustomer(customer, "Restart " + suffix, "US", suffix, false);
        String order = World.id("O-1001", suffix);
        String item = World.id("I-1001-1", suffix);
        model.toolCall("check_refund",
                "{\"order_id\":\"" + order + "\",\"item_id\":\"" + item + "\",\"reason\":\"DAMAGED_ON_ARRIVAL\"}");
        model.enqueue(ScriptedModel.AGENT, request -> {
            Matcher m = CHECK_ID.matcher(String.join("\n", request.messages().stream()
                    .filter(x -> x.role() == Message.Role.TOOL).map(Message::content).toList()));
            String checkId = null;
            while (m.find()) {
                checkId = m.group(1);
            }
            return ScriptedModel.toolCalls(model.call("issue_refund", "{\"refund_check_id\":\"" + checkId + "\"}"));
        });
        model.reply("Please confirm the refund on the card.");

        String caseId = commands.postCustomerMessage(customer, null, "m1", "My coffee maker arrived broken.").caseId();
        await().atMost(Duration.ofSeconds(30)).until(() -> resolution.forCase(caseId).stream()
                .anyMatch(a -> a.status() == ActionStatus.AWAITING_CONFIRMATION));
        ActionView card = resolution.forCase(caseId).getFirst();

        // Commerce commits, then the worker dies before the answer is recorded anywhere.
        faults.afterNextCommit(() -> {
            Thread.ofVirtual().start(workers::kill);
            try {
                Thread.sleep(Duration.ofMinutes(2)); // until the kill interrupts this activity
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            // An Error, not an exception the service handles: a dead worker runs nothing more (no lookup by key).
            throw new AssertionError("the worker died before recording the answer");
        });
        commands.confirm(customer, caseId, card.actionId(), card.bindingHash(), true);
        await().atMost(Duration.ofSeconds(20)).until(() -> !workers.isRunning() && refunds(item) == 1);
        assertThat(resolution.view(card.actionId()).status()).isEqualTo(ActionStatus.SUBMITTING);

        workers.start(); // a new worker: it replays the case from history and retries the submission
        await().atMost(Duration.ofSeconds(90))
                .until(() -> resolution.view(card.actionId()).status() == ActionStatus.SUCCEEDED);
        assertThat(refunds(item)).isEqualTo(1);
        assertThat(jdbc.sql("select idempotency_key from commerce.refunds where item_id = :i").param("i", item)
                .query(String.class).single()).isEqualTo(card.actionId());
    }

    private long refunds(String item) {
        return jdbc.sql("select count(*) from commerce.refunds where item_id = :i").param("i", item)
                .query(Long.class).single();
    }
}
