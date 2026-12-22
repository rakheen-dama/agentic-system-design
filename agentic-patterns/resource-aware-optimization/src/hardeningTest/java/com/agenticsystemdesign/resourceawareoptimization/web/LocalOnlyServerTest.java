package com.agenticsystemdesign.resourceawareoptimization.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelAdapter;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ScriptedModel;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * The host check is part of the running app, over a real connection: a mock request may leave the filter out. A plain
 * socket, because Java's HttpClient won't let a caller choose the Host header.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "agent.model.provider=scripted")
class LocalOnlyServerTest {

    @LocalServerPort
    int port;

    @Autowired
    ModelAdapter model;

    @Test
    void theRunningAppRefusesARunForAnotherHost() throws IOException {
        assertThat(post("evil.example")).isEqualTo("HTTP/1.1 403");
        assertThat(post("127.0.0.1:" + (port + 1))).as("another port's name").isEqualTo("HTTP/1.1 403");
        assertThat(((ScriptedModel) model).received()).isEmpty();

        assertThat(post("127.0.0.1:" + port)).isEqualTo("HTTP/1.1 200");
        assertThat(((ScriptedModel) model).received()).hasSize(12);
    }

    /** @return the status line's protocol and code */
    private String post(String host) throws IOException {
        byte[] body = "{\"policy\": \"FAST_ONLY\"}".getBytes(StandardCharsets.UTF_8);
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(30_000);
            OutputStream out = socket.getOutputStream();
            out.write(("POST /queue/run HTTP/1.1\r\nHost: " + host + "\r\nContent-Type: application/json\r\n"
                    + "Content-Length: " + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(body);
            out.flush();
            InputStream in = socket.getInputStream();
            StringBuilder line = new StringBuilder();
            for (int c = in.read(); c != -1 && c != '\r'; c = in.read()) {
                line.append((char) c);
            }
            return line.substring(0, Math.min(12, line.length()));
        }
    }
}
