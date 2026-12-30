package com.agenticsystemdesign.workflows.route;

import com.agenticsystemdesign.workflows.P;
import com.agenticsystemdesign.workflows.metered.Run;
import java.util.*;

/** LiveRoute tutorial|fair|strongest|ours wordings|heldout times default|0 */
public class LiveRoute {
    static final List<String> WORDINGS = List.of("I can't make Thursday, please cancel it.", "Cancel what I've booked for the 7th.",
            "Something came up, I have to drop Thursday's session.", "Thursday doesn't work for me any more, can you take it off?",
            "Please free up my Thursday slot, I don't need it now.");
    static final String[][] HELD_OUT = {{"When does the gym close on Saturdays?", "info"}, {"Is there a fee if I cancel late?", "info"},
            {"Do you open on New Year's Day?", "info"}, {"Take me off Saturday's yoga.", "classes"}, {"What time is my swimming on Thursday?", "classes"},
            {"What time do I have the studio from?", "rooms"}, {"We won't need the badminton court after all.", "rooms"},
            {"There's a £24 payment I don't recognise.", "payments"}, {"Is RM-118 why I paid £24?", "payments"}, {"Was I billed twice for my membership?", "payments"},
            {"Please cancel my booking.", "ask"}, {"What's the reference for my booking?", "ask"}, {"What time am I booked in?", "ask"},
            {"Can you cancel the one at the weekend?", "ask"}, {"Is my booking still on?", "ask"},
            {"Who won the football last night?", "ask"}, {"Write me a cover letter.", "ask"}, {"What's the weather tomorrow?", "ask"}};

    public static void main(String[] a) {
        Double temperature = a[3].equals("0") ? Double.valueOf(0) : null;
        List<String[]> cases = a[1].equals("heldout") ? List.of(HELD_OUT) : WORDINGS.stream().map(w -> new String[]{w, "ask"}).toList();
        long read = 0, written = 0; Map<String, Integer> kinds = new TreeMap<>();
        for (String[] c : cases) {
            Map<String, Integer> went = new TreeMap<>(), lost = new TreeMap<>(); String last = "";
            for (int i = 0; i < Integer.parseInt(a[2]); i++) {
                long t0 = System.nanoTime(); Run run = P.run(); Centre centre = new Centre(); var m = P.model(run);
                var graph = switch (a[0]) {
                    case "tutorial" -> DocumentedRoute.build(DocumentedRoute.OneTeam.Tutorial.class, m.as("router", 100, temperature), m.as("desk", 300, null), centre);
                    case "fair" -> DocumentedRoute.build(DocumentedRoute.OneTeam.Fair.class, m.as("router", 100, temperature), m.as("desk", 300, null), centre);
                    case "strongest" -> DocumentedRoute.build(DocumentedRoute.OneTeam.Strongest.class, m.as("router", 100, temperature), m.as("desk", 300, null), centre);
                    default -> RouteGraph.build(m, centre);
                };
                var result = graph.invokeWithAgenticScope(Map.of("message", c[0], "classes", centre.list(Centre.Kind.CLASS), "rooms", centre.list(Centre.Kind.ROOM)));
                Object decided = a[0].equals("ours") ? ((Fits) result.agenticScope().readState("fits")).candidates() : result.agenticScope().readState("category");
                went.merge(String.valueOf(decided), 1, Integer::sum); lost.merge(centre.cancelled().toString(), 1, Integer::sum);
                read += P.sum(run, "input", "router"); written += P.sum(run, "output", "router"); last = P.line(result.result()) + "   [" + P.agents(run) + " " + (System.nanoTime() - t0) / 1_000_000 + " ms, " + P.bill(run) + "]";
                String to = switch (String.valueOf(decided).replaceAll("[\\[\\]]", "")) { case "CLASS_BOOKINGS" -> "classes"; case "ROOM_HIRE" -> "rooms"; case "CENTRE_INFO" -> "info"; case "PAYMENTS" -> "payments"; default -> "ask"; };
                kinds.merge(c[1].equals(to) ? "right" : c[1].equals("ask") ? "GUESSED" : to.equals("ask") ? "asked needlessly" : "WRONG TEAM", 1, Integer::sum);
            }
            System.out.println(c[0] + "  key " + c[1] + "\n    router " + went + "\n    cancelled " + lost + "\n    last reply: " + last);
        }
        System.out.println("TOTAL " + String.join(" ", a) + ": " + kinds + "; router read " + read + ", wrote " + written);
    }
}
