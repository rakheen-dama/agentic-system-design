package com.agenticsystemdesign.personalassistant.memory;

import com.agenticsystemdesign.personalassistant.cell.CellRegistry;
import com.agenticsystemdesign.personalassistant.memory.MemoryWorkflow.ForgetResult;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * What the assistant remembers about the signed-in user (the token's subject, nobody else), and the way to make it
 * forget: {@code GET /memory}, {@code POST /memory/forget {what}}. The forget goes through the user's memory workflow,
 * so it waits its turn behind any memory job in flight.
 */
@RestController
class MemoryController {

    record ForgetRequest(String what) { }

    record MemoryView(List<Memory.ProfileFact> profile, List<JdbcMemory.Note> notes) { }

    private final CellRegistry cells;
    private final MemoryStore store;
    private final MemoryCommands commands;

    MemoryController(CellRegistry cells, MemoryStore store, MemoryCommands commands) {
        this.cells = cells;
        this.store = store;
        this.commands = commands;
    }

    @GetMapping("/memory")
    MemoryView memory(@AuthenticationPrincipal Jwt jwt) {
        JdbcMemory memory = store.of(cells.cell(jwt.getSubject()));
        return new MemoryView(memory.profile(), memory.notes());
    }

    @PostMapping("/memory/forget")
    ForgetResult forget(@AuthenticationPrincipal Jwt jwt, @RequestBody ForgetRequest request) {
        if (request == null || request.what() == null || request.what().isBlank()) {
            throw new IllegalArgumentException("say what to forget");
        }
        cells.cell(jwt.getSubject()); // 404 for a user without a cell
        return commands.forget(jwt.getSubject(), request.what().strip());
    }
}
