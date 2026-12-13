package com.agenticsystemdesign.agentsandharnesses.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.publish.TeammateMergeController;
import com.agenticsystemdesign.agentsandharnesses.sandbox.SandboxProbeController;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Hardening, not the lesson. The demo's own endpoints (the sandbox probe starts containers, the teammate merge moves
 * the destination branch) don't exist unless the demo turns them on, and then answer only a maintainer.
 */
class DemoEndpointsHardeningTest extends HarnessTestSupport {

    @Test
    void demoEndpointsExistOnlyWhenTurnedOnAndAnswerOnlyAMaintainer() throws Exception {
        // Off by default: no bean, so no route.
        new ApplicationContextRunner()
                .withUserConfiguration(TeammateMergeController.class, SandboxProbeController.class)
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(TeammateMergeController.class)
                        .doesNotHaveBean(SandboxProbeController.class));

        // On (as demo.sh and these tests run the app): a triager or a nameless caller is refused.
        for (String user : List.of("tom", "")) {
            http().perform(post("/demo/code-host/merge").header(Identity.HEADER, user))
                    .andExpect(status().isForbidden());
            http().perform(post("/sandbox/probe").header(Identity.HEADER, user))
                    .andExpect(status().isForbidden());
        }
    }
}
