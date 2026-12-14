package com.agenticsystemdesign.personalassistant.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.personalassistant.conversation.Conversations;
import com.agenticsystemdesign.personalassistant.gateway.Message;
import com.agenticsystemdesign.personalassistant.gateway.ScriptedModel;
import com.agenticsystemdesign.personalassistant.support.DevServerTemporal;
import com.agenticsystemdesign.personalassistant.support.PostgresContainer;
import com.agenticsystemdesign.personalassistant.cell.CellRegistry;
import com.agenticsystemdesign.personalassistant.temporal.Workers;
import com.agenticsystemdesign.personalassistant.world.Persona;
import com.agenticsystemdesign.personalassistant.world.WorldSetup;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The lesson's reliability requirement on a real Temporal server: the worker dies mid-task, after the calendar tool
 * ran and while the next model call is in flight. A new worker replays the task from its history and finishes it: the
 * completed tool step is not run again, and the user gets one answer. (The in-memory test server can't move a dead
 * worker's tasks, so this runs on the dev server in a container, in real time: about a minute, the model activity's
 * start-to-close timeout.)
 */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.world.seed=false",
        "agent.world.today=2026-12-14"})
@Import({PostgresContainer.class, DevServerTemporal.class})
class WorkerRestartHardeningTest {

    @Autowired Conversations conversations;
    @Autowired ScriptedModel model;
    @Autowired Workers workers;
    @Autowired WorldSetup world;
    @Autowired CellRegistry cells;
    @Autowired TaskStores tasks;
    @Autowired JdbcClient control;

    @AfterEach
    void restart() {
        if (!workers.isRunning()) {
            workers.start();
        }
    }

    @Test
    void aTaskWhoseWorkerDiedFinishesOnANewWorkerWithoutRedoingItsSteps() {
        Persona maya = Persona.mayaLike("t_" + UUID.randomUUID().toString().substring(0, 8));
        world.install(maya);
        model.toolCall("get_calendar_events", "{\"start\":\"2026-12-18T17:00:00Z\",\"end\":\"2026-12-18T23:00:00Z\"}");
        AtomicBoolean died = new AtomicBoolean();
        model.enqueue(ScriptedModel.AGENT, request -> {
            // The worker dies while this model call is in flight; the call never answers.
            died.set(true);
            Thread.ofVirtual().start(workers::kill);
            try {
                Thread.sleep(Duration.ofMinutes(2)); // until the kill interrupts this activity
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new AssertionError("the worker died during the model call");
        });
        model.reply("You're free after 19:00 on Friday.");

        String taskId = maya.userId() + "-" + conversations.post(maya.userId(), "Am I free on Friday evening?");
        await().atMost(Duration.ofSeconds(30)).until(() -> died.get() && !workers.isRunning());

        workers.start(); // a new worker: Temporal hands it the task; it replays the history and retries the model call
        TaskStore store = tasks.of(cells.cell(maya.userId()));
        await().atMost(Duration.ofSeconds(120)).until(() -> store.find(taskId)
                .map(t -> t.status() == TaskStatus.DONE).orElse(false));

        // The calendar was read once (the step that completed before the crash was replayed, not re-run)...
        assertThat(control.sql("select count(*) from tool_calls where task_id = :t and tool = 'get_calendar_events'")
                .param("t", taskId).query(Long.class).single()).isEqualTo(1);
        // ...and the history holds one result for it and one answer.
        var history = store.history(taskId).stream().map(StoredMessage::message).toList();
        assertThat(history.stream().filter(m -> m.role() == Message.Role.TOOL)).hasSize(1);
        assertThat(history.getLast().content()).isEqualTo("You're free after 19:00 on Friday.");
    }
}
