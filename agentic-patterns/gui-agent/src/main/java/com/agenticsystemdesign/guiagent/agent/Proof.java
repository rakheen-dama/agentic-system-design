package com.agenticsystemdesign.guiagent.agent;

import com.agenticsystemdesign.guiagent.browser.Browser;
import com.agenticsystemdesign.guiagent.browser.BrowserException;
import com.agenticsystemdesign.guiagent.browser.Element;
import com.agenticsystemdesign.guiagent.browser.Look;
import com.agenticsystemdesign.guiagent.run.Run;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/**
 * Answers one question after a press: did <em>this row</em> change as expected? It loads the page afresh, so what it
 * reads comes from the server and not from a page that may be behind, and asks for two things at once: no element reads
 * as the one pressed, and there is one more row that reads as expected than in the look the press was made from. An
 * older row that already said "Cancelled" proves nothing. Neither the driver's verdict nor the model's word counts.
 */
public class Proof {

    static final int LOOKS = 5;

    private final Duration pause;

    public Proof(Duration pause) {
        this.pause = pause;
    }

    /** @return the row as the fresh page shows it, or empty if no fresh page showed the change */
    public Optional<String> of(Run run, Browser browser, Look pressedFrom, Element pressed, String rowAfter) {
        long before = pressedFrom.rows(rowAfter);
        try {
            for (int i = 1; i <= LOOKS; i++) {
                browser.open(pressedFrom.url());
                Look now = Looks.take(run, browser);
                boolean changed = now.page().equals(pressed.page()) && now.reading(pressed).isEmpty()
                        && now.rows(rowAfter) == before + 1;
                run.record("PROOF", Map.of("look", i, "changed", changed));
                if (changed) {
                    return Optional.of(rowAfter);
                }
                if (i < LOOKS) {
                    Thread.sleep(pause);
                }
            }
        } catch (BrowserException e) {
            run.record("PROOF", Map.of("error", String.valueOf(e.getMessage())));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return Optional.empty();
    }
}
