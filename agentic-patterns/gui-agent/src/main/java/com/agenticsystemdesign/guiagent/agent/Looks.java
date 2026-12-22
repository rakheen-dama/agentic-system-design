package com.agenticsystemdesign.guiagent.agent;

import com.agenticsystemdesign.guiagent.browser.Browser;
import com.agenticsystemdesign.guiagent.browser.Look;
import com.agenticsystemdesign.guiagent.run.Run;
import java.util.HashMap;
import java.util.Map;

/** A look, written into the run's trace as the model would read it. */
final class Looks {

    private Looks() { }

    static Look take(Run run, Browser browser) {
        Look look = browser.look();
        Map<String, Object> data = new HashMap<>(Map.of("url", look.url(), "page", look.page(),
                "elements", look.elements().stream().map(PagePrompt::line).toList(), "refused", look.refused()));
        if (look.screenshot() != null) {
            data.put("screenshot", look.screenshot());
        }
        run.record("LOOK", data);
        return look;
    }
}
