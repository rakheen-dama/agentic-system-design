package com.agenticsystemdesign.personalassistant.task;

import com.agenticsystemdesign.personalassistant.gateway.Message;
import java.util.List;
import java.util.Optional;

/**
 * Port (WP0): one user's tasks and each task's history, in the user's database ({@link TaskStores#of}). The history
 * is the loop's checkpoint: the model reply and its tool calls are saved before any tool runs, each result after it
 * ran, so a resumed task rebuilds exactly what the model has seen. Every append is idempotent by its dedupe key.
 */
public interface TaskStore {

    /** Creates the task (RUNNING), or returns it if it exists. */
    Task create(String taskId, String goal);

    Optional<Task> find(String taskId);

    /** The user's tasks, most recently updated first. */
    List<Task> recent(int limit);

    void update(String taskId, TaskStatus status, String summary);

    /** Starts the task's next run: RUNNING, runs + 1; returns the run number. Idempotent per {@code runKey}. */
    int startRun(String taskId, String runKey);

    /** Appends one message to the task's history; returns its seq (the first seq for a dedupe key already used). */
    int append(String taskId, int run, Message message, String dedupeKey);

    List<StoredMessage> history(String taskId);

    /** Saves a big tool output (a whole page) and returns its reference. */
    String saveArtifact(String taskId, String url, String content);

    /** @return the artifact's content from {@code offset}, at most {@code length} characters, or empty */
    Optional<String> readArtifact(String ref, int offset, int length);
}
