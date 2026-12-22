package com.agenticsystemdesign.guiagent.browser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The Java side of the driver's protocol, with {@code /bin/sh} standing in for Node: a driver that stays silent is
 * killed within the limit, one that exits or answers nonsense is an error, and all three are UNKNOWN during a press.
 */
class NodeBrowserTest {

    private static final Duration LIMIT = Duration.ofMillis(300);

    private static NodeBrowser driver(String script) {
        return new NodeBrowser(List.of("/bin/sh", "-c", script), LIMIT, null, "test");
    }

    @Test
    void aDriverThatNeverAnswersIsKilledWithinTheLimit() {
        NodeBrowser silent = driver("trap '' TERM; while true; do sleep 1; done");
        long start = System.nanoTime();
        assertThatThrownBy(silent::look).isInstanceOf(BrowserException.class).hasMessageContaining("no answer within");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(LIMIT.plusSeconds(2));
        assertThat(silent.alive()).isFalse();

        assertThat(driver("while true; do sleep 1; done").press(10, true).verdict()).isEqualTo(Verdict.UNKNOWN);
    }

    @Test
    void aDriverThatExitsOrAnswersNonsenseIsAnError() {
        assertThatThrownBy(() -> driver("exit 0").look()).isInstanceOf(BrowserException.class);
        assertThatThrownBy(() -> driver("read line; echo 'not json'; cat >/dev/null").look())
                .isInstanceOf(BrowserException.class).hasMessageContaining("isn't JSON");
        assertThatThrownBy(() -> driver("read line; echo '[1]'; cat >/dev/null").look())
                .isInstanceOf(BrowserException.class);

        assertThat(driver("exit 0").press(10, true).verdict()).isEqualTo(Verdict.UNKNOWN);
        assertThat(driver("read line; echo 'not json'; cat >/dev/null").press(10, true).verdict())
                .isEqualTo(Verdict.UNKNOWN);
        assertThat(driver("read line; echo '{\"verdict\":\"MAYBE\"}'; cat >/dev/null").press(10, true).verdict())
                .as("a verdict nobody knows").isEqualTo(Verdict.UNKNOWN);
        assertThat(driver("read line; echo '{\"verdict\":\"CHANGED\",\"detail\":\"now B\"}'; cat >/dev/null")
                .press(10, true)).isEqualTo(new Browser.Pressed(Verdict.CHANGED, "now B"));
    }

    @Test
    void closingItsInputEndsTheProcess() throws InterruptedException {
        NodeBrowser polite = driver("cat >/dev/null");
        polite.close();
        assertThat(polite.alive()).isFalse();

        NodeBrowser deaf = driver("trap '' TERM; exec 0</dev/null; while true; do sleep 1; done");
        long start = System.nanoTime();
        deaf.close();
        assertThat(deaf.alive()).as("killed after the limit").isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(LIMIT.plusSeconds(2));
    }
}
