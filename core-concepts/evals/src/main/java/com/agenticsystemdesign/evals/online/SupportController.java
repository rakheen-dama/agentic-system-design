package com.agenticsystemdesign.evals.online;

import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The customer-facing side. {@code POST /support/chat {customerId, message}} answers one message;
 * {@code POST /support/conversations/{id}/feedback {rating: UP|DOWN, comment?}} records a thumbs up or down.
 * The customer id is a request field because this is a demo (README, "Laptop vs production": a real app takes it
 * from the session).
 */
@RestController
class SupportController {

    private final SupportService support;
    private final Feedback feedback;

    SupportController(SupportService support, Feedback feedback) {
        this.support = support;
        this.feedback = feedback;
    }

    record ChatRequest(String customerId, String message) { }

    record FeedbackRequest(Feedback.Rating rating, String comment) { }

    @PostMapping("/support/chat")
    SupportService.Reply chat(@RequestBody ChatRequest request) {
        if (request.customerId() == null || request.message() == null || request.message().isBlank()) {
            throw new IllegalArgumentException("customerId and message are required");
        }
        return support.chat(request.customerId(), request.message());
    }

    @PostMapping("/support/conversations/{id}/feedback")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, String> feedback(@PathVariable String id, @RequestBody FeedbackRequest request) {
        if (request.rating() == null) {
            throw new IllegalArgumentException("rating must be UP or DOWN");
        }
        feedback.record(id, request.rating(), request.comment());
        return Map.of("conversationId", id, "rating", request.rating().name());
    }

    @ExceptionHandler(NoSuchElementException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    Map<String, String> notFound(NoSuchElementException e) {
        return Map.of("error", e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> badRequest(IllegalArgumentException e) {
        return Map.of("error", e.getMessage());
    }
}
