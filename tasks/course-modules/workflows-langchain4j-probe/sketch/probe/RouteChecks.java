package com.agenticsystemdesign.workflows.route;
import com.agenticsystemdesign.workflows.*;
import com.agenticsystemdesign.workflows.metered.Run;
import java.util.*;
class RouteChecks {
    static Centre centre; static Run run;
    static String go(Stub s, Stub.Reply... replies) { s.got.clear(); s.answer = Stub.inTurn(replies); run = P.run(); centre = new Centre();
        try { return String.valueOf(RouteGraph.build(P.model(run, s.url()), centre).invoke(Map.of("message", "m", "classes", "c", "rooms", "r"))); } catch (RuntimeException e) { return "THROWS " + e; } }
    static Stub.Reply fits(String list) { return Stub.says("{\"candidates\":" + list + "}"); }
    public static void main(String[] a) throws Exception { try (Stub s = new Stub(null)) {
        Stub.Reply cancelsAll = Stub.calls("cancel_class", "{\"ref\":\"CL-207\"}"), room = Stub.calls("cancel_room", "{\"ref\":\"RM-118\"}"), done = Stub.says("Done.");
        String r = go(s, fits("[\"CLASS_BOOKINGS\",\"ROOM_HIRE\"]"), room, done);
        P.check("C3 two teams fit: the member is asked, nothing is cancelled", r.equals("Is this about your class bookings or your room hire? If not, please put it another way.") && s.got.size() == 1 && centre.cancelled().isEmpty(), r + centre.cancelled());
        r = go(s, fits("[\"ROOM_HIRE\"]"), room, done);
        P.check("C3 one team fits: it does the work", r.equals("Done.") && centre.cancelled().toString().contains("RM-118") && s.got.size() == 3, r + centre.cancelled() + s.got.size());
        s.got.clear(); s.answer = Stub.inTurn(room, done); centre = new Centre(); var picked = RouteGraph.run(P.model(P.run(), s.url()), centre, "m", Fits.Team.ROOM_HIRE); P.check("C3 the member's pick goes past the router", picked.cancelled().size() == 1 && s.got.size() == 2, picked + "" + s.got.size());
        r = go(s, fits("[\"ROOM_HIRE\",\"ROOM_HIRE\"]"), room, done); P.check("H a team named twice is one team", centre.cancelled().size() == 1, r);
        for (String x : List.of("{\"candidates\":[]}", "{\"candidates\":[null]}", "{\"candidates\":[1]}", "{\"candidates\":null}", "{\"candidates\":[\"SPA\"]}", "{\"candidates\":[\"ROOM_HIRE\",\"SPA\"]}", "{}", "null", "", "ROOM_HIRE", "[\"ROOM_HIRE\"]", "Either {\"candidates\":[\"CLASS_BOOKINGS\"]} or {\"candidates\":[\"ROOM_HIRE\"]}")) {
            r = go(s, Stub.says(x), room, done); P.check("H router says " + (x.isEmpty() ? "nothing" : x), r.startsWith("Is this about your class bookings or your room hire or opening") && s.got.size() == 1 && centre.cancelled().isEmpty(), r + s.got.size() + centre.cancelled()); }
        r = go(s, Stub.fails(400), room, done); P.check("H the router's call fails: asked", r.startsWith("Is this about") && centre.cancelled().isEmpty(), r);
        r = go(s, fits("[\"ROOM_HIRE\"]"), room, Stub.fails(400)); P.check("H fails after the cancellation: sorry, and the desk still knows what it did", r.startsWith("Sorry") && centre.cancelled().size() == 1, r + centre.cancelled());
        r = go(s, fits("[\"ROOM_HIRE\"]"), room, Stub.says("")); P.check("H says nothing after the cancellation: the desk still knows", centre.cancelled().size() == 1, r + centre.cancelled()); System.out.println("      reply was: " + r);
        r = go(s, fits("[\"ROOM_HIRE\"]"), Stub.calls("cancel_room", "{\"ref\":\"nothing\"}")); P.check("H a tool for ever: ends at the step cap", run.totals().calls() == 20 && r.startsWith("Sorry"), r + run.totals());
        r = go(s, fits("[\"ROOM_HIRE\"]"), Stub.calls("cancel_room", "{}"), done); P.check("H a tool without its argument", centre.cancelled().isEmpty() && r.equals("Done."), r);
        r = go(s, fits("[\"ROOM_HIRE\"]"), Stub.calls("cancel_room", "\"broken\""), done); P.check("H a tool call that can't be read: sorry, and nothing is cancelled", r.startsWith("Sorry") && centre.cancelled().isEmpty(), r);
        r = go(s, fits("[\"ROOM_HIRE\"]"), Stub.calls("cancel_room", "{\"ref\":{\"a\":1}}"), done); P.check("H an argument of the wrong type", centre.cancelled().isEmpty(), r); System.out.println("      reply was: " + r);
        r = go(s, fits("[\"CENTRE_INFO\"]"), room, done); P.check("H a team without a tool asks for one", centre.cancelled().isEmpty(), r); System.out.println("      reply was: " + r);
        r = go(s, fits("[\"ROOM_HIRE\"]"), Stub.calls("cancel_class", "{\"ref\":\"CL-207\"}"), done); P.check("H the room desk asks for the class desk's tool", centre.cancelled().isEmpty(), r); System.out.println("      reply was: " + r);
    } }
}
