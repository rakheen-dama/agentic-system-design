package com.agenticsystemdesign.a2a.caterer.task;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import org.a2aproject.sdk.server.ServerCallContext;
import org.a2aproject.sdk.server.auth.TaskAuthorizationProvider;
import org.a2aproject.sdk.server.auth.TaskOperation;
import org.a2aproject.sdk.server.tasks.InMemoryTaskStore;
import org.a2aproject.sdk.spec.Part;
import org.a2aproject.sdk.spec.Task;
import org.springframework.stereotype.Component;

/**
 * Every task, who owns it, and which message opened it: three things in one store, so that none can be there without the
 * others. In production that is one database and one transaction, together with the holds.
 */
@Component
public class TaskBook extends InMemoryTaskStore implements TaskAuthorizationProvider {

    /** Where the first send's {@link Opening} travels in the SDK's call context. */
    static final String OPENING = "opening";

    record Key(String caller, String messageId) { }

    /** The first send of a message. Its task is "opened" when the SDK has made its id, "saved" when it can be read. */
    record Opening(List<Part<?>> parts, CompletableFuture<String> opened, CompletableFuture<String> saved) {
        Opening(List<Part<?>> parts) {
            this(parts, new CompletableFuture<>(), new CompletableFuture<>());
        }
    }

    private final Map<Key, Opening> openings = new ConcurrentHashMap<>();
    private final Map<String, Opening> unsaved = new ConcurrentHashMap<>();
    private final Map<String, String> owners = new ConcurrentHashMap<>();

    /** Null for the first send of this message, or else that first send. */
    Opening open(Key key, Opening mine) {
        return openings.putIfAbsent(key, mine);
    }

    /** After the SDK has answered the first send: if that opened no task, the message id is free again. */
    void release(Key key, Opening mine) {
        if (!mine.opened().isDone() && openings.remove(key, mine)) {
            mine.saved().completeExceptionally(new IllegalStateException("the first send was refused"));
        }
    }

    /** The SDK calls this when it has made the task's id and before the agent starts. */
    @Override
    public void recordOwnership(ServerCallContext context, String taskId, TaskOperation operation) {
        owners.putIfAbsent(taskId, context.getUser().getUsername());
        if (context.getState().get(OPENING) instanceof Opening opening) {
            unsaved.put(taskId, opening);
            opening.opened().complete(taskId);
        }
    }

    @Override
    public void save(Task task, boolean replicated) {
        super.save(task, replicated);
        Opening opening = unsaved.remove(task.id());
        if (opening != null) {
            opening.saved().complete(task.id());
        }
    }

    // ── Who may do what: the SDK asks before every operation ─────────

    @Override
    public boolean checkCreate(ServerCallContext context, TaskOperation operation) {
        return context.getUser().isAuthenticated();
    }

    /** Listing asks with the id "" whether the caller may list at all, and then about every task. */
    @Override
    public boolean checkRead(ServerCallContext context, String taskId, TaskOperation operation) {
        return operation == TaskOperation.LIST_TASKS && taskId.isEmpty() ? context.getUser().isAuthenticated()
                : owns(context, taskId);
    }

    @Override
    public boolean checkWrite(ServerCallContext context, String taskId, TaskOperation operation) {
        return owns(context, taskId);
    }

    @Override
    public boolean isTaskRecorded(String taskId) {
        return owners.containsKey(taskId);
    }

    /** No owner means no access. */
    private boolean owns(ServerCallContext context, String taskId) {
        return context.getUser().isAuthenticated() && context.getUser().getUsername().equals(owners.get(taskId));
    }

    /** Task id to owner, for the kitchen's own view of its work. */
    public Map<String, String> owners() {
        return Map.copyOf(owners);
    }

    /** For the demo. */
    public void clear() {
        owners.keySet().forEach(this::delete);
        owners.clear();
        openings.clear();
        unsaved.clear();
    }
}
