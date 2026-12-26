package com.agenticsystemdesign.a2a.desk.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.agenticsystemdesign.a2a.desk.DeskHouse;
import com.agenticsystemdesign.a2a.run.Run;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What of a card the hall believes: an address at the partner's origin, streaming and the skill, within a limit. */
class PartnerDirectoryTest {

    private static final Duration LIMIT = Duration.ofMillis(500);

    private final CountDownLatch testIsOver = new CountDownLatch(1);
    private volatile String card;
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/.well-known/agent-card.json", exchange -> {
            if (card == null) { // accepts the call and stays silent
                try {
                    testIsOver.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                exchange.close();
                return;
            }
            byte[] body = card.replace("$URL", url()).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        testIsOver.countDown();
        server.stop(0);
    }

    @Test
    void aCardIsUsedOnlyWithStreamingAndTheSkill() {
        card = card(true, "event-menu");
        assertThat(find()).isPresent();
        card = card(false, "event-menu");
        assertThat(find()).as("no streaming").isEmpty();
        card = card(true, "wedding-cake");
        assertThat(find()).as("another skill").isEmpty();
    }

    @Test
    void aSilentCardServerCostsItsLimitAndNoMore() {
        card = null;
        long start = System.nanoTime();
        // without its limit the fetch would wait for ever: this fails instead of hanging the build
        assertThat(assertTimeoutPreemptively(LIMIT.plusSeconds(5), this::find)).isEmpty();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(LIMIT.plusSeconds(1));
    }

    @Test
    void aPartnerWithoutATokenIsNoPartner() {
        for (String[] settings : new String[][] {{null, "http://x", "t"}, {"K", " ", "t"}, {"K", "http://x", null}}) {
            assertThatIllegalArgumentException().as(String.join(", ", String.valueOf(settings[0]), settings[1]))
                    .isThrownBy(() -> new DeskHouse.PartnerSettings(settings[0], settings[1], settings[2]));
        }
    }

    /** The card is read without our token, but the partner knows it from the orders before. */
    @Test
    void aCardThatRepeatsOurTokenDoesNotGetItIntoTheTrace() {
        card = card(true, "event-menu").replace("$URL/a2a", "http://no address, but secret");
        Run run = new Run("test", 1, 1);
        assertThat(findWith(run)).isEmpty();
        assertThat(run.trace().toString()).contains("CARD_REFUSED", "[token]").doesNotContain("secret");
    }

    private Optional<Partner> find() {
        return findWith(new Run("test", 1, 1));
    }

    private Optional<Partner> findWith(Run run) {
        DeskHouse.Settings settings = new DeskHouse.Settings(LocalDate.parse("2027-01-04"), LIMIT,
                List.of(new DeskHouse.PartnerSettings("Stub", url(), "secret")));
        return new PartnerDirectory(settings).find("event-menu", run, Duration.ofMinutes(1), Drop.NEVER);
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static String card(boolean streaming, String skill) {
        return """
                {"name": "Stub", "description": "d", "version": "1",
                 "supportedInterfaces": [{"protocolBinding": "JSONRPC", "url": "$URL/a2a", "protocolVersion": "1.0"}],
                 "capabilities": {"streaming": %s}, "defaultInputModes": ["application/json"],
                 "defaultOutputModes": ["application/json"],
                 "skills": [{"id": "%s", "name": "n", "description": "d", "tags": ["t"]}]}""".formatted(streaming, skill);
    }
}
