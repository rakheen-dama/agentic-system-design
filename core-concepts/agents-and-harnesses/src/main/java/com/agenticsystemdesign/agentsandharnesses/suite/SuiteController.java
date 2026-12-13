package com.agenticsystemdesign.agentsandharnesses.suite;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.web.Identity;
import java.util.List;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * {@code POST /suite}: runs the task suite on the app's own workers and model, and answers with the report when the
 * last run has ended (minutes on a local model: call it with no client timeout). The report is also saved to
 * {@code agent.evals.output-dir}, so a dropped connection loses nothing. Maintainers only: a suite spends money.
 * One suite at a time: a second request while one runs gets 409, so the suite cap holds across requests; while a run
 * of an earlier suite could not be confirmed stopped, a request gets 503 naming it.
 * An endpoint rather than a separate CLI so the suite runs on exactly what the demo runs (one app, one config, one
 * set of workers) and goes through the same identity check as every other request.
 */
@RestController
class SuiteController {

    /** Both optional: the defaults are {@code agent.evals.issues} and {@code agent.evals.repeats}. */
    record SuiteRequest(List<String> issues, Integer repeats) { }

    private static final int MAX_REPEATS = 10;

    private final TaskSuite suite;
    private final Identity identity;
    private final AgentProperties.Evals defaults;

    SuiteController(TaskSuite suite, Identity identity, AgentProperties properties) {
        this.suite = suite;
        this.identity = identity;
        this.defaults = properties.evals();
    }

    @PostMapping("/suite")
    TaskSuite.Report run(@RequestHeader(name = Identity.HEADER, required = false) String user,
                         @RequestBody(required = false) SuiteRequest request) {
        if (!identity.isMaintainer(user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "only a maintainer may run the suite");
        }
        List<String> issues = request == null || request.issues() == null || request.issues().isEmpty()
                ? defaults.issues() : request.issues();
        int repeats = request == null || request.repeats() == null ? defaults.repeats() : request.repeats();
        if (repeats < 1 || repeats > MAX_REPEATS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "repeats must be 1-" + MAX_REPEATS);
        }
        try {
            return suite.run(issues, repeats);
        } catch (NoSuchElementException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (TaskSuite.SuiteAlreadyRunning e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage());
        } catch (TaskSuite.RunNotStopped e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        }
    }
}
