package com.agenticsystemdesign.parallelization.web;

import com.agenticsystemdesign.parallelization.demo.HangingServer;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The far end of the calls that hang: which connections are still open, and which were hung up. */
@RestController
@RequestMapping("/demo/hangs")
@ConditionalOnBooleanProperty("agent.demo.faults")
class DemoController {

    private final HangingServer server;

    DemoController(HangingServer server) {
        this.server = server;
    }

    @GetMapping
    List<HangingServer.Hang> hangs() {
        return server.hangs();
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void release() {
        server.release();
    }
}
