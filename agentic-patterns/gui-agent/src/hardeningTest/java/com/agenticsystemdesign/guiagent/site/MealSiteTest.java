package com.agenticsystemdesign.guiagent.site;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The demo site answers only to its own host, and takes a cancellation only from its own page: a page elsewhere in the
 * coordinator's browser, or one reached by DNS rebinding, can't cancel a meal.
 */
class MealSiteTest {

    @Test
    void onlyItsOwnPageCanCancelAMeal() throws IOException {
        MealRound round = new MealRound();
        try (MealSite site = new MealSite(round, 0, "http://127.0.0.1:1/menu")) {
            int port = Integer.parseInt(site.url().substring(site.url().lastIndexOf(':') + 1));
            String self = "127.0.0.1:" + port;

            assertThat(send(port, "GET / HTTP/1.1", "Host: " + self)).isEqualTo(200);
            assertThat(send(port, "GET / HTTP/1.1", "Host: localhost:" + port)).isEqualTo(200);
            assertThat(send(port, "GET / HTTP/1.1", "Host: rebound.example:" + port)).isEqualTo(403);

            assertThat(send(port, "POST /orders/4/cancel HTTP/1.1", "Host: " + self)).as("no origin").isEqualTo(403);
            assertThat(send(port, "POST /orders/4/cancel HTTP/1.1", "Host: " + self, "Origin: http://evil.example",
                    "Sec-Fetch-Site: cross-site")).isEqualTo(403);
            assertThat(send(port, "POST /orders/clear HTTP/1.1", "Host: " + self, "Origin: null")).isEqualTo(403);
            assertThat(round.cancelled()).isEmpty();

            assertThat(send(port, "POST /orders/4/cancel HTTP/1.1", "Host: " + self, "Origin: http://" + self,
                    "Sec-Fetch-Site: same-origin")).isEqualTo(200);
            assertThat(round.cancelled()).containsExactly("Mrs A. Okafor");
        }
    }

    private static int send(int port, String requestLine, String... headers) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            OutputStream out = socket.getOutputStream();
            String request = requestLine + "\r\n" + String.join("\r\n", List.of(headers))
                    + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
            out.write(request.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = socket.getInputStream();
            String status = new String(in.readNBytes(12), StandardCharsets.US_ASCII); // "HTTP/1.1 200"
            return Integer.parseInt(status.substring(9, 12));
        }
    }
}
