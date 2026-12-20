package com.agenticsystemdesign.parallelization.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"agent.model.provider=scripted", "agent.demo.faults=false"})
class FaultsSwitchedOffTest {

    @LocalServerPort
    private int port;

    @Test
    void withoutTheSwitchNobodyCanInjectAFault() {
        RestClient http = RestClient.create("http://127.0.0.1:" + port);
        int status = http.post().uri("/reviews").contentType(MediaType.APPLICATION_JSON)
                .body("{\"faults\": {\"fees\": \"HANG\"}}").exchange((_, response) -> response.getStatusCode().value());
        assertThat(status).isEqualTo(400);
        assertThat((int) http.get().uri("/demo/hangs").exchange((_, response) -> response.getStatusCode().value()))
                .as("the hanging server isn't there either").isEqualTo(404);
    }
}
