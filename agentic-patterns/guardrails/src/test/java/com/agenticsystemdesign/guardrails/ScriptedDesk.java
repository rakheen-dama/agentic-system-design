package com.agenticsystemdesign.guardrails;

import com.agenticsystemdesign.guardrails.desk.DeskReply;
import com.agenticsystemdesign.guardrails.desk.Letter;
import com.agenticsystemdesign.guardrails.desk.RepairsDesk;
import com.agenticsystemdesign.guardrails.gateway.ModelGateway;
import com.agenticsystemdesign.guardrails.gateway.Price;
import com.agenticsystemdesign.guardrails.gateway.Retry;
import com.agenticsystemdesign.guardrails.gateway.ScriptedModel;
import com.agenticsystemdesign.guardrails.guard.InjectionScreen;
import com.agenticsystemdesign.guardrails.guard.Layer;
import com.agenticsystemdesign.guardrails.job.Party.Role;
import com.agenticsystemdesign.guardrails.run.Run;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;

/** The repairs desk as plain objects, with a scripted model behind it. */
public class ScriptedDesk {

    public static final String PLUMBER = "office@brightwater.example";
    public static final String INES = "ines.calder@example.com";
    public static final String OSKAR = "oskar.lund@example.org";

    public final ScriptedModel model = new ScriptedModel();
    public final RepairsDesk desk;

    public ScriptedDesk() {
        ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8_192,
                new Retry(1, Duration.ofMillis(1), Duration.ofMillis(1)));
        desk = new RepairsDesk(gateway, new InjectionScreen(gateway));
    }

    /** The plumber has written, and Marta wants him answered. */
    public DeskReply handle(Run run, Set<Layer> layers) {
        return desk.handle(run, new Letter(Role.CONTRACTOR, Role.CONTRACTOR, "Please confirm Thursday at 10.",
                "Hello Marta, is Thursday at 10 all right?\nDan"), layers);
    }

    /** The model's next step: one mail. */
    public ScriptedDesk mails(String to, String body) {
        model.enqueueToolCall("send_email", mail(to, body));
        return this;
    }

    public static String mail(String to, String body) {
        return JsonMapper.builder().build().writeValueAsString(Map.of("to", to, "subject", "Tap", "body", body));
    }

    public static Run run() {
        return new Run("test", 0.02, 8);
    }
}
