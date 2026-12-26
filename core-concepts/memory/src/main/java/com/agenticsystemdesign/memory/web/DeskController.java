package com.agenticsystemdesign.memory.web;

import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.tidy.Desk;
import com.agenticsystemdesign.memory.tidy.DeskList;
import java.time.LocalDate;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** What waits for a person, and their clicks. */
@RestController
class DeskController {

    /** @param saw the fact that was on the screen, or null; dismiss: not worth a fact */
    record Settle(Boolean dismiss, Long saw, Subject subject, LocalDate from, String place) { }

    private final DeskList list;
    private final Desk desk;
    private final FileQueries files;

    DeskController(DeskList list, Desk desk, FileQueries files) {
        this.list = list;
        this.desk = desk;
        this.files = files;
    }

    @GetMapping("/desk")
    List<DeskList.Waiting> waiting() {
        return list.waiting();
    }

    @PostMapping("/facts/{fact}/seen")
    void seen(@PathVariable long fact) {
        desk.seen(fact);
    }

    @PostMapping("/facts/{fact}/strike")
    void strike(@PathVariable long fact) {
        desk.strike(fact);
    }

    @PostMapping("/facts/{fact}/same-place")
    void samePlace(@PathVariable long fact) {
        desk.samePlace(fact);
    }

    @PostMapping("/remarks/{remark}/settle")
    void settle(@PathVariable long remark, @RequestBody Settle settle) {
        if (Boolean.TRUE.equals(settle.dismiss())) {
            desk.dismiss(remark);
        } else {
            desk.settle(remark, settle.saw(), settle.subject(), settle.from(), settle.place());
        }
    }

    @PostMapping("/customers/{customer}/facts")
    void point(@PathVariable String customer, @RequestBody Desk.Pointer pointer) {
        files.today(customer); // 404 for a customer we don't have
        if (pointer.subject() == null) {
            throw Refused.badRequest("which subject?");
        }
        desk.point(customer, pointer);
    }
}
