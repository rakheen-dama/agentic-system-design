package com.agenticsystemdesign.personalassistant.conversation;

import com.agenticsystemdesign.personalassistant.cell.CellRegistry;
import com.agenticsystemdesign.personalassistant.task.TaskStores;
import java.time.Instant;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Component 1, the front door: {@code POST /messages} accepts a message at once (202 with its seq, before any reply),
 * {@code GET /messages} streams the conversation (SSE, resumable), {@code GET /tasks} lists the user's tasks. The
 * user is the token's subject, and only their cell is opened.
 */
@RestController
class MessagesController {

    static final int MAX_MESSAGE_CHARS = 4000;

    record PostMessage(String text) { }

    record Accepted(long seq) { }

    record TaskView(String taskId, String goal, String summary, String status, int runs, Instant updatedAt) { }

    private final Conversations conversations;
    private final MessageStreams streams;
    private final CellRegistry cells;
    private final EventLogs logs;
    private final TaskStores tasks;

    MessagesController(Conversations conversations, MessageStreams streams, CellRegistry cells, EventLogs logs,
                       TaskStores tasks) {
        this.conversations = conversations;
        this.streams = streams;
        this.cells = cells;
        this.logs = logs;
        this.tasks = tasks;
    }

    @PostMapping("/messages")
    ResponseEntity<Accepted> post(@AuthenticationPrincipal Jwt jwt, @RequestBody PostMessage body) {
        if (body.text() == null || body.text().isBlank() || body.text().length() > MAX_MESSAGE_CHARS) {
            throw new IllegalArgumentException("a message is 1 to " + MAX_MESSAGE_CHARS + " characters");
        }
        return ResponseEntity.accepted().body(new Accepted(conversations.post(jwt.getSubject(), body.text())));
    }

    @GetMapping(path = "/messages", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(@AuthenticationPrincipal Jwt jwt,
                      @RequestHeader(name = "Last-Event-ID", required = false) Long lastEventId,
                      @RequestParam(required = false) Long after) {
        long cursor = lastEventId != null ? lastEventId : after != null ? after : 0;
        return streams.open(jwt.getSubject(), logs.of(cells.cell(jwt.getSubject())), cursor, jwt.getExpiresAt());
    }

    @GetMapping("/tasks")
    List<TaskView> tasks(@AuthenticationPrincipal Jwt jwt) {
        return tasks.of(cells.cell(jwt.getSubject())).recent(50).stream()
                .map(t -> new TaskView(t.taskId(), t.goal(), t.summary(), t.status().name(), t.runs(), t.updatedAt()))
                .toList();
    }
}
