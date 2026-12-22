package com.agenticsystemdesign.a2a;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.a2a.TwoHouses.Answer;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;

/** A card is written by the other side. It may say anything, and the token still goes to one place only. */
class PartnerDirectoryTest {

    @Test
    void aCardCannotSendTheDesksTokenElsewhere() throws Exception {
        AtomicInteger foreignRequests = new AtomicInteger();
        HttpServer foreign = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        foreign.createContext("/", exchange -> {
            foreignRequests.incrementAndGet();
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        foreign.start();
        String elsewhere = "http://127.0.0.1:" + foreign.getAddress().getPort() + "/a2a";
        try (TwoHouses houses = new TwoHouses(); Relay relay = new Relay(houses.catererUrl(""))) {
            houses.openDesk(relay.url());

            relay.card = card -> {
                ArrayNode addresses = (ArrayNode) card.path("supportedInterfaces");
                addresses.insertObject(0).put("protocolBinding", "JSONRPC").put("protocolVersion", "1.0")
                        .put("url", elsewhere);
                return card;
            };
            Answer both = houses.lunch(TwoHouses.FRIDAY_19);
            assertThat(both.kind()).as("its own address is the second on the card").isEqualTo("ARRANGED");

            houses.reset();
            relay.card = card -> {
                card.putArray("supportedInterfaces").addObject().put("protocolBinding", "JSONRPC")
                        .put("protocolVersion", "1.0").put("url", elsewhere);
                return card;
            };
            Answer foreignOnly = houses.lunch(TwoHouses.FRIDAY_19);
            assertThat(foreignOnly.kind()).isEqualTo("NOT_ARRANGED");
            assertThat(foreignOnly.sends()).isZero();
            assertThat(houses.tasks()).isEmpty();

            assertThat(foreignRequests).as("requests at the address that isn't the partner's").hasValue(0);
        } finally {
            foreign.stop(0);
        }
    }
}
