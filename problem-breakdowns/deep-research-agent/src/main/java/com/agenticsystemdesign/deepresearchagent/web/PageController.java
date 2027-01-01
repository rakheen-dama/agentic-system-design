package com.agenticsystemdesign.deepresearchagent.web;

import com.agenticsystemdesign.deepresearchagent.ledger.Ledger;
import com.agenticsystemdesign.deepresearchagent.report.PageText;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** {@code GET /pages/{id}}: a page as it was saved before any model read it. */
@RestController
class PageController {

    private final Ledger ledger;

    PageController(Ledger ledger) {
        this.ledger = ledger;
    }

    @GetMapping(path = "/pages/{id:[0-9]{1,9}}", produces = MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8")
    String page(@PathVariable int id) {
        return ledger.page(id).map(PageText::of)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no such page"));
    }
}
