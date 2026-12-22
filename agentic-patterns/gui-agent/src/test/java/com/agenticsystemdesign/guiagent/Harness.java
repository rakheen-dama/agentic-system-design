package com.agenticsystemdesign.guiagent;

import com.agenticsystemdesign.guiagent.agent.Approvals;
import com.agenticsystemdesign.guiagent.agent.GuiAgent;
import com.agenticsystemdesign.guiagent.agent.Proof;
import com.agenticsystemdesign.guiagent.agent.SafePress;
import com.agenticsystemdesign.guiagent.agent.SiteRules;
import com.agenticsystemdesign.guiagent.browser.Browsers;
import com.agenticsystemdesign.guiagent.gateway.ModelAdapter;
import com.agenticsystemdesign.guiagent.gateway.ModelGateway;
import com.agenticsystemdesign.guiagent.gateway.ModelRequest;
import com.agenticsystemdesign.guiagent.gateway.ModelResponse;
import com.agenticsystemdesign.guiagent.gateway.Price;
import com.agenticsystemdesign.guiagent.gateway.Retry;
import com.agenticsystemdesign.guiagent.gateway.ScriptedModel;
import com.agenticsystemdesign.guiagent.run.Runs;
import java.time.Duration;

/** The agent with a scripted model and the browsers it is given, built as the app builds it. */
public final class Harness {

    public static final String OKAFOR_REQUEST = "Mrs Okafor is in hospital. Please cancel her meal for tomorrow.";

    public final ScriptedModel model;
    public final Runs runs = new Runs(0.02, 8);
    public final Approvals approvals;
    public final GuiAgent agent;

    public Harness(Browsers browsers) {
        this(browsers, Duration.ofMinutes(5));
    }

    public Harness(Browsers browsers, Duration hold) {
        this(new ScriptedModel(), browsers, Pages.SITE, hold, Duration.ofMillis(1));
    }

    /** As the app builds it, with any model, browsers and site. */
    public Harness(ModelAdapter adapter, Browsers browsers, String site, Duration hold, Duration proofPause) {
        model = adapter instanceof ScriptedModel scripted ? scripted : null;
        approvals = new Approvals(hold);
        ModelGateway gateway = new ModelGateway(adapter, new Price(0.10, 0.50, 0.01), 8192,
                new Retry(3, Duration.ofMillis(500), Duration.ofSeconds(8)));
        agent = new GuiAgent(gateway, runs, browsers, site, new SiteRules(), new SafePress(), new Proof(proofPause),
                approvals);
    }

    /** One scripted browser for every run. */
    public static Harness with(ScriptedBrowser browser) {
        return new Harness(name -> browser);
    }

    public static ModelResponse press(int number) {
        return ScriptedModel.toolCall("press", "{\"number\": " + number + "}");
    }

    public Harness presses(int... numbers) {
        for (int n : numbers) {
            model.enqueue(request -> press(n));
        }
        return this;
    }

    /** What the model was last told: the last message of its last request. */
    public String lastToldModel() {
        ModelRequest last = model.received().getLast();
        return last.messages().getLast().content();
    }
}
