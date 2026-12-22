package com.agenticsystemdesign.a2a.caterer.a2a;

import org.a2aproject.sdk.jsonrpc.common.wrappers.ListTasksResult;
import org.a2aproject.sdk.server.ServerCallContext;
import org.a2aproject.sdk.server.tasks.TaskStore;
import org.a2aproject.sdk.spec.ListTasksParams;
import org.a2aproject.sdk.spec.Task;

/**
 * In front of the task book: lets something happen exactly after one of the SDK's reads of a task. An event that falls
 * between the SDK's look at a task and its subscription is hard to meet by luck, and easy to build.
 */
public final class Gate implements TaskStore {

    private final TaskStore book;
    private Thread watched;
    private Runnable then;
    private int left;

    public Gate(TaskStore book) {
        this.book = book;
    }

    /** Counts the reads of the calling thread from now on. */
    public void afterRead(int read, Runnable then) {
        this.then = then;
        this.left = read;
        this.watched = Thread.currentThread();
    }

    @Override
    public Task get(String taskId) {
        Task task = book.get(taskId);
        if (Thread.currentThread() == watched && --left == 0) {
            then.run();
        }
        return task;
    }

    @Override
    public void save(Task task, boolean replicated) {
        book.save(task, replicated);
    }

    @Override
    public void delete(String taskId) {
        book.delete(taskId);
    }

    @Override
    public ListTasksResult list(ListTasksParams params, ServerCallContext context) {
        return book.list(params, context);
    }
}
