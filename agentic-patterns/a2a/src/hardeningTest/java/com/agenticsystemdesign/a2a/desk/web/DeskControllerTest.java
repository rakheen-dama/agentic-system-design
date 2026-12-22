package com.agenticsystemdesign.a2a.desk.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.a2a.TwoHouses;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Orders the desk doesn't take: nothing is sent, and nothing is quietly corrected. */
class DeskControllerTest {

    @Test
    void anOrderThatBreaksTheRulesIsA400AndReachesNobody() {
        try (TwoHouses houses = new TwoHouses(); TwoHouses.Desk desk = houses.anotherDesk(houses.catererUrl(""))) {
            String good = TwoHouses.FRIDAY_19;
            for (String request : new String[] {"", "\"order\": null", good.replace("25", "0"), good.replace("25", "201"),
                    good.replace("4", "26"), good.replace("4", "-1"), good.replace("4", "6.5"),
                    good.replace("\"guests\": 25, ", ""), good.replace("\"vegans\": 4, ", ""),
                    good.replace(", \"noNuts\": false", ""), good.replace("2027-03-19", "2027-01-03"),
                    good.replace("2027-03-19", "soon"), good + ", \"limitSeconds\": 0",
                    good + ", \"limitSeconds\": 301", good + ", \"drop\": \"SOMETIMES\""}) {
                assertThat(desk.ask(request).statusCode()).as(request).isEqualTo(400);
            }
            assertThat(houses.tasks()).isEmpty();
        }
    }

    /** By DNS rebinding a page in the user's browser can reach 127.0.0.1 under its own name: the Host header says so. */
    @Test
    void aLunchFromAnotherHostOrAFormIsRefusedAndSendsNothing() throws Exception {
        try (TwoHouses houses = new TwoHouses(); TwoHouses.Desk desk = houses.anotherDesk(houses.catererUrl(""))) {
            String body = "{" + TwoHouses.FRIDAY_19 + "}";
            assertThat(raw(desk, "evil.example", "application/json", body)).startsWith("HTTP/1.1 403");
            assertThat(raw(desk, "127.0.0.1:" + desk.port(), "application/x-www-form-urlencoded", "order=x"))
                    .startsWith("HTTP/1.1 415");
            assertThat(houses.tasks()).as("no A2A message was sent").isEmpty();
            assertThat(raw(desk, "127.0.0.1:" + desk.port(), "application/json", body)).startsWith("HTTP/1.1 200");
        }
    }

    /** Java's HTTP client won't let a caller choose the Host header, so this writes the request itself. */
    private static String raw(TwoHouses.Desk desk, String host, String type, String body) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", desk.port())) {
            byte[] content = body.getBytes(StandardCharsets.UTF_8);
            socket.getOutputStream().write(("POST /lunches HTTP/1.1\r\nHost: " + host + "\r\nContent-Type: " + type
                    + "\r\nContent-Length: " + content.length + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().write(content);
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
