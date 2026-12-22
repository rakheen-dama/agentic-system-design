package com.agenticsystemdesign.guiagent.agent;

import com.agenticsystemdesign.guiagent.browser.Browser;
import com.agenticsystemdesign.guiagent.browser.Browser.Pressed;
import com.agenticsystemdesign.guiagent.browser.Element;
import com.agenticsystemdesign.guiagent.browser.Look;
import com.agenticsystemdesign.guiagent.browser.Verdict;
import com.agenticsystemdesign.guiagent.run.Run;
import java.util.List;
import java.util.Map;

/**
 * Presses one element, and presses again only when the driver knows that nothing was delivered: then it looks again
 * and goes on only if exactly one element reads as the chosen one did (page heading, role, name and row), wherever it
 * is now. No model is asked: what was chosen, or approved, was that row, and code can recognise it. After a press that
 * may have landed it stops, whatever happens next.
 */
public class SafePress {

    static final int TRIES = 3;

    /**
     * @param verdict the last press's, or null when no row read as chosen any more
     * @param look    the look the last press was made from, or the last look when nothing was pressed
     * @param element the element pressed last
     */
    public record Result(Verdict verdict, Look look, Element element, String why) {

        public boolean mayHaveLanded() {
            return verdict != null && !verdict.nothingDelivered();
        }
    }

    public Result press(Run run, Browser browser, Look look, Element chosen, boolean guarded) {
        Element target = chosen;
        for (int attempt = 1; ; attempt++) {
            Pressed pressed = browser.press(target.number(), guarded);
            run.record("PRESS", Map.of("number", target.number(), "verdict", pressed.verdict().name(),
                    "detail", pressed.detail(), "guarded", guarded));
            if (!pressed.verdict().nothingDelivered()) {
                return new Result(pressed.verdict(), look, target, pressed.detail());
            }
            look = Looks.take(run, browser);
            List<Element> same = look.reading(chosen);
            if (same.size() != 1 || attempt == TRIES) {
                String why = same.isEmpty() ? "no element reads as the one chosen any more"
                        : same.size() > 1 ? same.size() + " elements read as the one chosen"
                        : "it was refused " + TRIES + " times";
                return new Result(null, look, target, why);
            }
            target = same.getFirst();
        }
    }
}
