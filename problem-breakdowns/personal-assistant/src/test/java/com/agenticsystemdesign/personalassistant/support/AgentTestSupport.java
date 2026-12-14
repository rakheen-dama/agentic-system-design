package com.agenticsystemdesign.personalassistant.support;

import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.personalassistant.broker.Broker;
import com.agenticsystemdesign.personalassistant.conversation.Conversations;
import com.agenticsystemdesign.personalassistant.conversation.Event;
import com.agenticsystemdesign.personalassistant.conversation.EventLogs;
import com.agenticsystemdesign.personalassistant.conversation.EventType;
import com.agenticsystemdesign.personalassistant.gateway.Message;
import com.agenticsystemdesign.personalassistant.gateway.ModelRequest;
import com.agenticsystemdesign.personalassistant.gateway.ScriptedModel;
import com.agenticsystemdesign.personalassistant.memory.Memories;
import com.agenticsystemdesign.personalassistant.task.StoredMessage;
import com.agenticsystemdesign.personalassistant.task.TaskStatus;
import com.agenticsystemdesign.personalassistant.task.TaskStores;
import com.agenticsystemdesign.personalassistant.world.Persona;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;

/** The agent's tests: the real broker and memory, and a few helpers to drive a user's conversation. */
public abstract class AgentTestSupport extends AssistantTestSupport {

    @Autowired protected Conversations conversations;
    @Autowired protected TaskStores tasks;
    @Autowired protected EventLogs logs;
    @Autowired protected Broker broker;
    @Autowired protected Memories memories;

    /** Posts a message; returns the id of the task it starts if it starts one (a task's id is its first seq). */
    protected String post(Persona user, String text) {
        return user.userId() + "-" + conversations.post(user.userId(), text);
    }

    protected void awaitStatus(Persona user, String taskId, TaskStatus status) {
        await().atMost(Duration.ofSeconds(20)).until(() -> tasks.of(cellOf(user)).find(taskId)
                .map(t -> t.status() == status).orElse(false));
    }

    protected List<Message> history(Persona user, String taskId) {
        return tasks.of(cellOf(user)).history(taskId).stream().map(StoredMessage::message).toList();
    }

    /** The user messages a task has, in order. */
    protected List<String> userMessages(Persona user, String taskId) {
        return history(user, taskId).stream().filter(m -> m.role() == Message.Role.USER).map(Message::content)
                .toList();
    }

    protected List<Event> events(Persona user, EventType type) {
        return logs.of(cellOf(user)).after(0).stream().filter(e -> e.type() == type).toList();
    }

    /** The agent calls made for one task, in order. */
    protected List<ModelRequest> agentCalls(String taskId) {
        return model.received(ScriptedModel.AGENT).stream().filter(r -> Objects.equals(r.taskId(), taskId)).toList();
    }

    /** Everything one call's context says, joined. */
    protected static String text(ModelRequest request) {
        return String.join("\n", request.messages().stream().map(Message::content).toList());
    }
}
