package com.agenticsystemdesign.a2a.caterer.web;

import com.agenticsystemdesign.a2a.caterer.a2a.Callers;
import com.agenticsystemdesign.a2a.caterer.kitchen.Kitchen;
import com.agenticsystemdesign.a2a.caterer.task.MenuExecutor;
import com.agenticsystemdesign.a2a.caterer.task.TaskBook;
import java.util.List;
import org.a2aproject.sdk.spec.Task;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** A look inside the kitchen, for its staff and the demo. Not part of the protocol, and the desk never calls it. */
@RestController
class BackOffice {

    record TaskView(String id, String caller, String state, int modelCalls) { }

    record Books(List<TaskView> tasks, List<Kitchen.Hold> holds) { }

    private final TaskBook book;
    private final MenuExecutor agent;
    private final Kitchen kitchen;
    private final Callers callers;

    BackOffice(TaskBook book, MenuExecutor agent, Kitchen kitchen, Callers callers) {
        this.book = book;
        this.agent = agent;
        this.kitchen = kitchen;
        this.callers = callers;
    }

    /** Before each of the three. A web page can't add this header by itself, so it can't fire the POSTs either. */
    @ModelAttribute
    void staffOnly(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        callers.requireStaff(authorization);
    }

    @GetMapping("/back-office")
    Books books() {
        return new Books(book.owners().entrySet().stream().map(owned -> {
            Task task = book.get(owned.getKey()); // null for a moment: the owner is recorded first
            return new TaskView(owned.getKey(), owned.getValue(), task == null ? "OPENING"
                    : task.status().state().name().replace("TASK_STATE_", ""), agent.modelCalls(owned.getKey()));
        }).toList(), kitchen.diary());
    }

    @PostMapping("/demo/reset")
    void reset() {
        agent.clear();
        book.clear();
        kitchen.clear();
        callers.restore();
    }

    @PostMapping("/demo/withdraw")
    void withdraw(@RequestParam String caller, @RequestParam int after) {
        callers.withdrawAfter(caller, after);
    }
}
