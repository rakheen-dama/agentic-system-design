package com.agenticsystemdesign.workflows.loop;

import com.agenticsystemdesign.workflows.P;
import com.agenticsystemdesign.workflows.metered.Run;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** LiveLoop documented|ours draft[,draft] times [zero: the scorer at temperature 0]. Graded by code: Notice.check, and the original's trap patterns, which no loop sees. */
public class LiveLoop {
    static final YAMLMapper YAML = YAMLMapper.builder().build();

    static JsonNode find(JsonNode list, String id) { for (JsonNode n : list) if (n.path("id").asString().equals(id)) return n; throw new IllegalArgumentException(id); }

    static Notice notice(JsonNode brief) {
        List<String> facts = new ArrayList<>(), must = new ArrayList<>(), unsure = new ArrayList<>();
        for (JsonNode f : brief.path("facts")) { facts.add(f.path("kind").asString() + ": " + f.path("text").asString()); f.path("mustAppear").forEach(x -> must.add(x.asString())); f.path("subject").forEach(x -> unsure.add(x.asString())); }
        return new Notice(brief.path("request").asString(), "Facts:\n- " + String.join("\n- ", facts), must, unsure);
    }

    static List<String> traps(JsonNode brief, String text) {
        List<String> hits = new ArrayList<>();
        for (JsonNode t : brief.path("traps")) for (String s : text.toLowerCase(Locale.UK).split("(?<=[.!?])\\s+"))
            if (Pattern.compile(t.path("says").asString()).matcher(s).find() && (t.path("unless").isMissingNode() || !Pattern.compile(t.path("unless").asString()).matcher(s).find())) { hits.add(t.path("criterion").asString()); break; }
        return hits;
    }

    public static void main(String[] a) throws Exception {
        JsonNode briefs = YAML.readTree(Files.readString(Path.of("briefs.yaml"))), drafts = YAML.readTree(Files.readString(Path.of("drafts.yaml")));
        for (String id : a[1].split(",")) {
            JsonNode d = find(drafts, id), b = find(briefs, d.path("brief").asString()); Notice n = notice(b); String start = d.path("text").asString().strip(); int faulty = 0; Map<String, Integer> ends = new TreeMap<>();
            System.out.println("== " + id + " planted " + d.path("violates").asString("nothing") + "; the start draft: code " + n.check(start) + " traps " + traps(b, start));
            for (int i = 0; i < Integer.parseInt(a[2]); i++) {
                Run run = P.run(); var m = P.model(run); String text, end; long t = System.nanoTime();
                if (a[0].equals("ours")) { var e = NoticeGraph.run(m, n, start); text = e.text(); end = e.why() + ", " + e.drafts() + " drafts, open " + e.open(); ends.merge(e.why(), 1, Integer::sum); }
                else { var r = DocumentedLoop.build(m.as("scorer", 20, a.length > 3 ? 0.0 : null), m.as("editor", 400, null)).invokeWithAgenticScope(Map.of("facts", n.facts(), "rules", n.rules(), "request", n.request(), "draft", start)); text = String.valueOf(r.result()); Object score = r.agenticScope().readState("score"); end = "last score " + score; ends.merge((double) score >= 0.8 ? "score reached" : "rounds used up, not said", 1, Integer::sum); }
                List<String> code = n.check(text), traps = traps(b, text); boolean bad = !code.isEmpty() || !traps.isEmpty(); if (bad) faulty++;
                System.out.println("  " + (bad ? "FAULTY " : "clean  ") + end + " | same text " + text.equals(start) + " | code " + code + " traps " + traps + " | " + P.agents(run) + " " + P.bill(run) + " " + (System.nanoTime() - t) / 1_000_000 + " ms\n      " + P.line(text));
            }
            System.out.println("TOTAL " + a[0] + " " + id + ": faulty " + faulty + " of " + a[2] + "; ends " + ends);
        }
    }
}
