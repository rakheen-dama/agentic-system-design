package com.agenticsystemdesign.approvals;

import static com.agenticsystemdesign.approvals.Theatre.PAID;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.h2.tools.Server;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

/** The app is killed at a named point, or two apps share one database. The other app is a process of its own. */
@Timeout(120)
class KillTest {

    /**
     * What is left, and what the same yes does when it is given again.
     *
     * @param said  what the card holds after the restart. {@code open} if nothing
     * @param again £ after the second yes
     */
    @ParameterizedTest
    @CsvSource({
        "ours,    BEFORE_THE_MONEY,        0, YES,  true,  0",  // lost, and it can't be given again
        "ours,    MONEY_BUT_NOT_THE_CARD,  0, YES,  true,  0",
        "ours,    AFTER_THE_MONEY,        64, YES,  false, 64",
        "ours,    AFTER_A_NO,              0, NO,   false, 0",
        "by-hand, BEFORE_THE_MONEY,        0, open, true,  64",
        "by-hand, MONEY_BUT_NOT_THE_CARD,  0, open, true,  64",
        "by-hand, AFTER_THE_MONEY,        64, YES,  false, 64"})
    void afterAKillNothingIsPaidTwice(String form, OtherApp.Stop at, int refunded, String said, boolean listed,
                                      int again, @TempDir Path folder) throws Exception {
        String url = theAppsOwnUrl(folder);
        String card;
        try (Theatre theatre = new Theatre(url)) {
            card = theatre.card(form, 64);
        }
        Process killed = otherApp(url, card, at.name());
        String printed = output(killed);
        assertThat(killed.waitFor()).as(printed).isEqualTo(OtherApp.KILLED);
        try (Theatre restarted = new Theatre(url)) {
            assertThat(restarted.order().refunded()).isEqualTo(refunded);
            assertThat(Objects.requireNonNullElse(restarted.cards.find(card).said(), "open")).isEqualTo(said);
            assertThat(restarted.waiting()).hasSize(listed ? 1 : 0);
            assertThat(restarted.cards.find(card).result()).isEqualTo(refunded == 64 ? PAID
                    : said.equals("NO") ? "Nothing was refunded now: Two seats would be £64." : null);
            try {
                assertThat(restarted.yes(card, 1).result()).isEqualTo(PAID);
            } catch (Conflict e) {
                assertThat(again).as("a 409").isEqualTo(refunded);
            }
            assertThat(restarted.order().refunded()).isEqualTo(again);
        }
    }

    @Test
    void aSecondAppCantOpenTheFile(@TempDir Path folder) throws Exception {
        String url = theAppsOwnUrl(folder);
        try (Theatre theatre = new Theatre(url)) {
            Process second = otherApp(url, theatre.card("ours", 64), "NEVER");
            assertThat(output(second)).contains("The file is locked").doesNotContain(PAID);
            assertThat(second.waitFor()).isNotZero();
            assertThat(theatre.order().refunded()).isZero();
        }
    }

    /** On a database server. Both stand at the card's row before either gets it. */
    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void ofTwoAppsThatClickAtOnceOneCounts(String form) throws Exception {
        String name = "mem:" + UUID.randomUUID();
        Server server = Server.createTcpServer("-tcpPort", "0").start();
        List<Process> two = new ArrayList<>();
        try (Theatre theatre = new Theatre("jdbc:h2:" + name + ";DB_CLOSE_DELAY=-1")) {
            String card = theatre.card(form, 64);
            String url = "jdbc:h2:tcp://127.0.0.1:" + server.getPort() + "/" + name + ";LOCK_TIMEOUT=60000";
            try (Connection row = theatre.hold("update cards set asks = asks")) {
                for (int i = 1; i <= 2; i++) {
                    two.add(otherApp(url, card, "NEVER"));
                    theatre.awaitWaiting(i);
                }
                row.commit();
            }
            List<String> came = List.of(output(two.getFirst()), output(two.getLast()));
            assertThat(came).filteredOn(text -> text.contains(PAID)).hasSize(1);
            assertThat(came).filteredOn(text -> text.contains("this card was answered before")).hasSize(1);
            assertThat(theatre.order().refunded()).isEqualTo(64);
        } finally {
            two.forEach(Process::destroyForcibly); // if the test fails, they would wait for ever
            server.stop();
        }
    }

    /** The one in application.yaml, with another folder: what it promises about a kill depends on its settings. */
    private static String theAppsOwnUrl(Path folder) {
        var yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yaml"));
        String url = Objects.requireNonNull(yaml.getObject()).getProperty("spring.datasource.url");
        assertThat(url).contains("file:./data/");
        return url.replace("./data", folder.toString());
    }

    private static Process otherApp(String... args) throws IOException {
        List<String> command = new ArrayList<>(List.of(ProcessHandle.current().info().command().orElseThrow(),
                "-cp", System.getProperty("java.class.path"), OtherApp.class.getName()));
        command.addAll(List.of(args));
        return new ProcessBuilder(command).redirectErrorStream(true).start();
    }

    private static String output(Process process) throws IOException {
        return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
}
