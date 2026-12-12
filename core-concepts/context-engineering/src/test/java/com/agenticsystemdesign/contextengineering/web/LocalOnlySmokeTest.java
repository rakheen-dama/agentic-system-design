package com.agenticsystemdesign.contextengineering.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.contextengineering.SpringSmokeTest;
import org.junit.jupiter.api.Test;

/** Security review finding: a web page in the user's browser must not be able to drive the demo app. */
class LocalOnlySmokeTest extends SpringSmokeTest {

    @Test
    void aCrossSitePageIsRefused() throws Exception {
        mvc.perform(post("/demo/reset").header("Origin", "https://evil.example")).andExpect(status().isForbidden());
        mvc.perform(post("/demo/reset").header("Origin", "null")).andExpect(status().isForbidden());
    }

    @Test
    void aRebindedHostIsRefused() throws Exception {
        mvc.perform(post("/demo/reset").header("Host", "evil.example:8082")).andExpect(status().isForbidden());
    }

    @Test
    void localClientsAndLocalPagesPass() throws Exception {
        mvc.perform(post("/demo/reset")).andExpect(status().isOk());
        mvc.perform(post("/demo/reset").header("Origin", "http://localhost:8082")).andExpect(status().isOk());
    }
}
