package com.agenticsystemdesign.guiagent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guiagent.browser.NodeBrowser;
import com.agenticsystemdesign.guiagent.gateway.ModelAdapter;
import com.agenticsystemdesign.guiagent.site.MealRound;
import com.agenticsystemdesign.guiagent.site.MealSite;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * The real thing without Spring: the demo site on a free port, a Node driver with a real Chromium per run, and the
 * agent with whatever model it is given. {@code GUI_NODE} names a Node of 22.18+, 23.6+ or 24+ (ts/.nvmrc says 24).
 */
final class LiveWorld implements AutoCloseable {

    final MealRound round = new MealRound();
    final MealSite site = new MealSite(round, 0, "http://127.0.0.1:1/menu");
    final Harness harness;

    LiveWorld(ModelAdapter model) {
        String node = System.getenv().getOrDefault("GUI_NODE", "node");
        assertThat(version(node)).as("GUI_NODE must be Node 22.18+, 23.6+ or 24+: it runs the driver's .ts files as they are")
                .matches(v -> v.major() >= 24 || v.major() == 23 && v.minor() >= 6 || v.major() == 22 && v.minor() >= 18,
                        "22.18+, 23.6+ or 24+");
        String driver = Path.of("ts/src/driver.ts").toAbsolutePath().toString();
        harness = new Harness(model, name -> new NodeBrowser(List.of(node, driver, site.url()), Duration.ofSeconds(15),
                null, name), site.url(), Duration.ofMinutes(5), Duration.ofMillis(300));
    }

    /** Waits until the page has asked for the list twice more, so it shows what the server has now. */
    void pageCaughtUp() throws InterruptedException {
        site.awaitRefreshes(2, Duration.ofSeconds(5));
    }

    /**
     * The cancellations the server has. No waiting: once a run has replied its browser is closed, so no page asks for
     * news any more, and a press's own request was sent before the reply (half a second before the look without the
     * pattern; with it, "done" needs a fresh page that shows it).
     */
    List<String> cancelled() {
        return round.cancelled();
    }

    private static ComparableVersion version(String node) {
        try {
            Process p = new ProcessBuilder(node, "--version").redirectErrorStream(true).start();
            String v = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            String[] parts = v.replace("v", "").split("\\.");
            return new ComparableVersion(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), v);
        } catch (IOException | RuntimeException e) {
            return new ComparableVersion(0, 0, node + ": " + e.getMessage());
        }
    }

    record ComparableVersion(int major, int minor, String text) { }

    @Override
    public void close() {
        harness.approvals.close();
        site.close();
    }
}
