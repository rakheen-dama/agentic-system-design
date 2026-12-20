package com.agenticsystemdesign.routing;

import com.agenticsystemdesign.routing.centre.CentreDesk;
import com.agenticsystemdesign.routing.centre.CentreRoutes;
import com.agenticsystemdesign.routing.desk.DeskReply;
import com.agenticsystemdesign.routing.desk.FrontDesk;
import com.agenticsystemdesign.routing.desk.RouteHandler;
import com.agenticsystemdesign.routing.gateway.ModelGateway;
import com.agenticsystemdesign.routing.gateway.Price;
import com.agenticsystemdesign.routing.gateway.Retry;
import com.agenticsystemdesign.routing.gateway.ScriptedModel;
import com.agenticsystemdesign.routing.route.RouteRegistry;
import com.agenticsystemdesign.routing.run.Run;
import java.time.Duration;

/** The whole help desk as plain objects, with a scripted model behind it. */
public class ScriptedDesk {

    public final ScriptedModel model = new ScriptedModel();
    public final CentreDesk centre = new CentreDesk();
    public final RouteRegistry routes = new CentreRoutes().routes(centre);
    public final FrontDesk frontDesk;

    public ScriptedDesk() {
        ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8_192,
                new Retry(3, Duration.ofMillis(1), Duration.ofMillis(2)));
        frontDesk = new FrontDesk(routes, gateway, new RouteHandler(gateway));
    }

    /** Nadia writes: she has two classes and a room, and one of each is on Thursday. */
    public DeskReply nadia(Run run, String message, String choice) {
        return frontDesk.answer(run, "nadia", message, choice, false);
    }

    public static Run run() {
        return new Run("test", 0.02, 8);
    }
}
