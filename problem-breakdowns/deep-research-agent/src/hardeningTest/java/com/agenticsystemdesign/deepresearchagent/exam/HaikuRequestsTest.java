package com.agenticsystemdesign.deepresearchagent.exam;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.gateway.AnthropicModel;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelAdapter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Claude Haiku 5.5 gets, letter for letter, what it got when it sat the exam. {@code haiku-requests.txt} has the hash of each
 * request of this small exam, as the code of commit a9e78bf0 sent them, before the module knew a model that thinks.
 */
class HaikuRequestsTest {

    @TempDir private Path folder;

    @Test
    void everyRequestToHaikuIsTheOneThatItGotInTheExam() throws Exception {
        List<String> sent = new ArrayList<>();
        try (StubClaude claude = new StubClaude(); Ledger ledger = Ledger.open(folder.resolve("ledger.txt"), 1)) {
            ModelAdapter haiku = new AnthropicModel("no key", claude.url(), "claude-haiku-5-5", Duration.ofSeconds(10), Recorded.JSON);
            new Exam(window -> haiku, Probe.agent(400, 1), ledger).sit(
                    List.of(StreetLightsKey.question("M1", 0), StreetLightsKey.question("C3", 0)), List.of(StreetLightsKey.decision(0)),
                    ResultsFile.open(folder.resolve("a.jsonl"), new Setup("filmed", "s", "w", "claude-haiku-5-5", "s", "abc", "d")));
            for (String body : claude.received) {
                sent.add(StubClaude.purpose(Recorded.JSON.readTree(body)) + " " + HexFormat.of().formatHex(
                        MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8))));
            }
        }
        assertThat(sent).isEqualTo(recorded());
    }

    private static List<String> recorded() throws IOException {
        try (InputStream in = HaikuRequestsTest.class.getResourceAsStream("/haiku-requests.txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
    }
}
