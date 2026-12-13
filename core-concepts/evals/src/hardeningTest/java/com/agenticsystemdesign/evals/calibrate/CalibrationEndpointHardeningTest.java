package com.agenticsystemdesign.evals.calibrate;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.evals.EvalsTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/** The calibration endpoints refuse a rubric id that isn't a rubric, and list what was measured. */
@EvalsTest
@AutoConfigureMockMvc
class CalibrationEndpointHardeningTest {

    @Autowired
    MockMvc mvc;

    @Test
    void anUnknownOrPathLikeRubricIsABadRequest() throws Exception {
        mvc.perform(post("/evals/judge/calibrate").param("rubric", "../scorecard"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(
                        "a rubric id is lowercase letters, digits and dashes, not ../scorecard"));
        mvc.perform(post("/evals/judge/calibrate").param("rubric", "v9-missing"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/evals/judge/calibrations")).andExpect(status().isOk());
    }
}
