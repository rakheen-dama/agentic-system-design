package com.agenticsystemdesign.rag.answer;

import com.agenticsystemdesign.rag.RagProperties;
import com.agenticsystemdesign.rag.access.UnknownUserException;
import com.agenticsystemdesign.rag.retrieve.SearchOptions;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * {@code POST /ask}. Who is asking comes from the {@code X-User} header (the demo's stand-in for a verified
 * identity; see the README's "Laptop vs production"); what they may read comes from the directory, never from
 * the request.
 */
@RestController
class AskController {

    /** @param options which retrieval techniques to use; leave out for the production defaults */
    record AskRequest(String conversationId, String question, SearchOptions options) { }

    private final Assistant assistant;
    private final RagProperties props;

    AskController(Assistant assistant, RagProperties props) {
        this.assistant = assistant;
        this.props = props;
    }

    @PostMapping("/ask")
    AskResult ask(@RequestHeader("X-User") String user, @RequestBody AskRequest request) {
        if (request.question() == null || request.question().isBlank()) {
            throw new IllegalArgumentException("question is required");
        }
        SearchOptions options = request.options() != null ? request.options()
                : SearchOptions.defaults(props.retrieval());
        return assistant.ask(user, request.conversationId(), request.question().strip(), options);
    }

    /** Someone the directory doesn't know gets no scope, so nothing at all: 403 on {@code /ask} and investigations. */
    @RestControllerAdvice
    static class UnknownUserIsForbidden {

        @ExceptionHandler(UnknownUserException.class)
        ProblemDetail forbidden(UnknownUserException e) {
            ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, e.getMessage());
            p.setTitle("unknown-user");
            return p;
        }
    }
}
