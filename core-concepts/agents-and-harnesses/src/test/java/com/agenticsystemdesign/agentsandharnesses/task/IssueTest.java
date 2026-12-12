package com.agenticsystemdesign.agentsandharnesses.task;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** An issue is private only if it says so: anything else gets the public audience's narrower tools. */
class IssueTest {

    private static Issue withVisibility(String v) {
        return new Issue("ISSUE-1", "t", "b", v, "r", "x");
    }

    @Test
    void visibility_fails_closed() {
        assertThat(withVisibility("private").audience()).isEqualTo(Audience.PRIVATE);
        assertThat(withVisibility(" Private ").audience()).isEqualTo(Audience.PRIVATE);
        assertThat(withVisibility("public").audience()).isEqualTo(Audience.PUBLIC);
        assertThat(withVisibility("internal").audience()).isEqualTo(Audience.PUBLIC);
        assertThat(withVisibility(null).audience()).isEqualTo(Audience.PUBLIC);
    }
}
