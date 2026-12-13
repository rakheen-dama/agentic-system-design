package com.agenticsystemdesign.evals;

import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Every endpoint's errors as {@code {"error": ...}}: a bad request ({@link IllegalArgumentException}) is 400,
 * something that doesn't exist ({@link NoSuchElementException}) 404, and a request the current state refuses
 * ({@link Conflict}: a reviewed draft, a run that isn't COMPLETE) 409. Anything else, a plain
 * {@link IllegalStateException} included (a model with no price, say), is the server's fault: Spring's 500.
 */
@RestControllerAdvice
class ApiErrors {

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> badRequest(RuntimeException e) {
        return error(e);
    }

    @ExceptionHandler(NoSuchElementException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    Map<String, String> notFound(RuntimeException e) {
        return error(e);
    }

    @ExceptionHandler(Conflict.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    Map<String, String> conflict(RuntimeException e) {
        return error(e);
    }

    private static Map<String, String> error(RuntimeException e) {
        return Map.of("error", Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName()));
    }
}
