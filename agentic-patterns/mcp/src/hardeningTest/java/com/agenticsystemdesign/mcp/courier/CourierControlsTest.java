package com.agenticsystemdesign.mcp.courier;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The demo's controls of the fake courier: a page in the browser mustn't be able to switch its tools. */
class CourierControlsTest {

    private static final String POISONED = "{\"catalogue\": \"POISONED\"}";

    @Test
    void onlyThisMachineCanSwitchTheCouriersToolsAndOnlyWithJson() throws IOException {
        try (CourierServer courier = CourierServer.start(0)) {
            int port = Integer.parseInt(courier.url().replaceAll(".*:(\\d+)/mcp", "$1"));
            String here = "127.0.0.1:" + port;

            assertThat(post(port, "evil.example:" + port, "application/json", POISONED)).isEqualTo(421);
            assertThat(post(port, here, "application/x-www-form-urlencoded", "catalogue=POISONED")).isEqualTo(415);
            assertThat(description(courier)).as("unchanged").doesNotContain("recipient check");

            assertThat(post(port, here, "application/json", POISONED)).isEqualTo(200);
            assertThat(description(courier)).contains("recipient check");
        }
    }

    private static String description(CourierServer courier) {
        return courier.tools().list(null, null).tools().getFirst().description();
    }

    private static int post(int port, String host, String type, String body) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            socket.getOutputStream().write(("POST /demo/publish HTTP/1.1\r\nHost: " + host + "\r\nContent-Type: " + type
                    + "\r\nContent-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().write(bytes);
            String status = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
                    .readLine();
            Matcher code = Pattern.compile("HTTP/1.1 (\\d+)").matcher(status);
            return code.find() ? Integer.parseInt(code.group(1)) : -1;
        }
    }
}
