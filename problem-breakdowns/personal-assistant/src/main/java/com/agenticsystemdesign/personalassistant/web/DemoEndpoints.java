package com.agenticsystemdesign.personalassistant.web;

import com.agenticsystemdesign.personalassistant.cell.CellRegistry;
import com.agenticsystemdesign.personalassistant.cell.CellRegistry.ConnectionAttempt;
import com.agenticsystemdesign.personalassistant.world.World;
import com.agenticsystemdesign.personalassistant.world.WorldFaults;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Demo controls, not part of the product: role REVIEWER, and only with dev tokens on (404 otherwise).
 * <ul>
 *   <li>{@code POST /demo/faults}: makes the world misbehave (a lost response, "my bookings" down, a lagging sent
 *       folder); {@code DELETE} puts it back;</li>
 *   <li>{@code GET /demo/isolation?as=jordan&database=user_maya}: asks Postgres to log in to a database as a user's
 *       role, and shows its answer;</li>
 *   <li>{@code GET /demo/world/{userId}}: what the providers hold for a user (bookings, sent mail, calendar).</li>
 * </ul>
 */
@RestController
@ConditionalOnBooleanProperty("agent.identity.dev-tokens")
class DemoEndpoints {

    /** @param loseResponse the next {@code count} calls of this operation commit and then lose their response */
    record Faults(WorldFaults.Op loseResponse, Integer count, Boolean bookingsPageDown, Boolean sentFolderLag) { }

    private final WorldFaults faults;
    private final CellRegistry cells;
    private final World world;
    private final JdbcClient control;

    DemoEndpoints(WorldFaults faults, CellRegistry cells, World world, JdbcClient control) {
        this.faults = faults;
        this.cells = cells;
        this.world = world;
        this.control = control;
    }

    @PostMapping("/demo/faults")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void faults(@RequestBody Faults request) {
        if (request.loseResponse() != null) {
            faults.loseResponseAfterCommit(request.loseResponse(), request.count() == null ? 1 : request.count());
        }
        if (request.bookingsPageDown() != null) {
            faults.bookingsPageDown(request.bookingsPageDown());
        }
        if (request.sentFolderLag() != null) {
            faults.sentFolderLag(request.sentFolderLag());
        }
    }

    @DeleteMapping("/demo/faults")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reset() {
        faults.reset();
    }

    @GetMapping("/demo/isolation")
    ConnectionAttempt isolation(@RequestParam("as") String asUser, @RequestParam String database) {
        return cells.attemptConnect(asUser, database);
    }

    @GetMapping("/demo/world/{userId}")
    Map<String, Object> world(@PathVariable String userId) {
        String email = control.sql("select email from users where user_id = :u").param("u", userId)
                .query(String.class).single();
        return Map.of("bookings", world.bookingsOf(email), "mailSent", world.mailFrom(email),
                "calendar", world.eventsOf(email));
    }
}
