package com.agenticsystemdesign.personalassistant.cell;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SuperuserTest {

    @Test
    void aLoginDoesNotShowItsPassword() {
        assertThat(new CellRegistry.Superuser("assistant", "made-up")).hasToString("Superuser[assistant]");
    }
}
