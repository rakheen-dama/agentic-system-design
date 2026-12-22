package com.agenticsystemdesign.mcp.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class JacksonVersionsTest {

    /** The MCP SDK lifts Jackson above the version that Spring Boot manages. It has to lift all of it. */
    @Test
    void theJacksonModulesHaveOneVersion() {
        // As text: two Versions are equal only if the module is the same one too.
        assertThat(tools.jackson.databind.cfg.PackageVersion.VERSION.toString())
                .isEqualTo(tools.jackson.core.json.PackageVersion.VERSION.toString());
    }
}
