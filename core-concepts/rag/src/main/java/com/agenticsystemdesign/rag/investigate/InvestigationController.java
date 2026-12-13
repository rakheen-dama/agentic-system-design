package com.agenticsystemdesign.rag.investigate;

import com.agenticsystemdesign.rag.RagProperties;
import com.agenticsystemdesign.rag.access.Directory;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * {@code POST /investigations}: the progress events as Server-Sent Events while the investigation runs, then one
 * {@code result} event with the whole investigation. {@code ?wait=true} returns the investigation, events
 * included, as JSON (for scripts and tests). An unknown asker is refused (403) before anything starts. A client
 * that disconnects stops receiving events; the run itself still ends at its caps.
 */
@RestController
class InvestigationController {

    /** @param maxSteps optional, and only ever lowers the configured step cap */
    record InvestigationRequest(String question, Integer maxSteps) { }

    private final Investigator investigator;
    private final Directory directory;
    private final RagProperties props;

    InvestigationController(Investigator investigator, Directory directory, RagProperties props) {
        this.investigator = investigator;
        this.directory = directory;
        this.props = props;
    }

    @PostMapping(path = "/investigations", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(@RequestHeader("X-User") String user, @RequestBody InvestigationRequest request) {
        String question = required(request);
        directory.scopeFor(user); // 403 now, not an error event later
        SseEmitter emitter = new SseEmitter(props.investigate().timeLimit().plusSeconds(60).toMillis());
        Thread.ofVirtual().name("investigation").start(() -> {
            try {
                Investigation result = investigator.investigate(user, question, request.maxSteps(), event -> send(emitter,
                        event.type(), event));
                send(emitter, "result", result);
                emitter.complete();
            } catch (RuntimeException e) {
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }

    @PostMapping(path = "/investigations", params = "wait=true", produces = MediaType.APPLICATION_JSON_VALUE)
    Investigation waitFor(@RequestHeader("X-User") String user, @RequestBody InvestigationRequest request) {
        return investigator.investigate(user, required(request), request.maxSteps(), InvestigationListener.NONE); // events included
    }

    private static String required(InvestigationRequest request) {
        if (request.question() == null || request.question().isBlank()) {
            throw new IllegalArgumentException("question is required");
        }
        return request.question().strip();
    }

    private static void send(SseEmitter emitter, String name, Object data) {
        try {
            emitter.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            // The client went away: keep going quietly, the caps still end the run.
        }
    }
}
