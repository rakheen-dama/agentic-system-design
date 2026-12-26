package com.agenticsystemdesign.personalassistant.identity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TokenResponseTest {

    /** Spring prints a response body at DEBUG. */
    @Test
    void anAnswerDoesNotShowItsToken() {
        assertThat(new DevTokens.TokenResponse("made-up", "Bearer", 60)).hasToString("TokenResponse[Bearer, 60]");
    }
}
