package com.agenticsystemdesign.guiagent.web;

import com.agenticsystemdesign.guiagent.agent.PagePrompt;
import com.agenticsystemdesign.guiagent.browser.Browser;
import com.agenticsystemdesign.guiagent.browser.Browsers;
import com.agenticsystemdesign.guiagent.browser.Look;
import com.agenticsystemdesign.guiagent.site.MealRound;
import com.agenticsystemdesign.guiagent.site.MealSite;
import com.agenticsystemdesign.guiagent.site.Order;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The demo's view of the server's own list, not through the agent, and its levers. Changes take JSON only. */
@RestController
class DemoController {

    private final MealRound round;
    private final MealSite site;
    private final Browsers browsers;
    private final Semaphore oneLook = new Semaphore(1);

    DemoController(MealRound round, MealSite site, Browsers browsers) {
        this.round = round;
        this.site = site;
        this.browsers = browsers;
    }

    @GetMapping("/demo/round")
    List<Order> round() {
        return round.tomorrow();
    }

    record LookAt(String path) { }

    /** A page as the model would read it, from a browser of its own, and where its picture is. One at a time. */
    @PostMapping(path = "/demo/look", consumes = MediaType.APPLICATION_JSON_VALUE)
    Map<String, Object> look(@RequestBody LookAt at) {
        if (!oneLook.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "a look is already running");
        }
        String path = at.path() == null || !at.path().startsWith("/") ? "/tomorrow" : at.path();
        try (Browser browser = browsers.start("look")) {
            browser.open(site.url() + path);
            Look look = browser.look();
            return Map.of("page", PagePrompt.page(look), "screenshot", String.valueOf(look.screenshot()));
        } finally {
            oneLook.release();
        }
    }

    @PostMapping(path = "/demo/reset", consumes = MediaType.APPLICATION_JSON_VALUE)
    void reset() {
        round.reset();
    }

    @PostMapping(path = "/demo/phone-order", consumes = MediaType.APPLICATION_JSON_VALUE)
    void phoneOrder() {
        round.phoneOrder();
    }

    @PostMapping(path = "/demo/change-meal", consumes = MediaType.APPLICATION_JSON_VALUE)
    void changeMeal() {
        round.changeMeal();
    }

    @PostMapping(path = "/demo/close-kitchen", consumes = MediaType.APPLICATION_JSON_VALUE)
    void closeKitchen() {
        round.closeKitchen();
    }
}
