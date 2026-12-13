package com.agenticsystemdesign.rag.trace;

import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /traces/{id}}: one question's stages, prompt contents and cost. Someone else's trace is a 404. */
@RestController
class TraceController {

    private final TraceStore traces;

    TraceController(TraceStore traces) {
        this.traces = traces;
    }

    @GetMapping("/traces/{id}")
    Map<String, Object> trace(@PathVariable String id, @RequestHeader("X-User") String user) {
        return traces.find(id, user).orElseThrow(() -> new NoSuchElementException("no trace " + id));
    }
}
