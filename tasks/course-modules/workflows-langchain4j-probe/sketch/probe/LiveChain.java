package com.agenticsystemdesign.workflows.chain;

import com.agenticsystemdesign.workflows.*;
import com.agenticsystemdesign.workflows.chain.Exhibit.Maker;
import com.agenticsystemdesign.workflows.metered.Run;
import dev.langchain4j.agentic.UntypedAgent;
import java.nio.file.*;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** LiveChain documented|ours museum|heldout times default|0 [ids]    heldout: the first step decides the grade, all steps run */
public class LiveChain {
    static final Map<String, String> MUSEUM = Map.of("compass", "Edith Varrick 1866", "figurehead", "Rufus Tean 1847", "quilt", "Martha Orme 1872", "telescope", "nobody", "barograph", "nobody");

    public static void main(String[] a) throws Exception {
        boolean museum = a[1].equals("museum"); Double t = a[3].equals("0") ? Double.valueOf(0) : null; Set<String> ids = a.length > 4 ? Set.of(a[4].split(",")) : Set.of();
        JsonNode file = YAMLMapper.builder().build().readTree(Files.readString(Path.of(museum ? "museum.yaml" : "held-out.yaml")));
        List<Maker> makers = new ArrayList<>(); file.path("makers").forEach(m -> makers.add(new Maker(m.path("name").asString(), m.path("from").asInt(), m.path("to").asInt())));
        Map<String, Integer> kinds = new TreeMap<>(); long read = 0, written = 0, calls = 0;
        for (JsonNode o : file.path(museum ? "exhibits" : "objects")) {
            String id = o.path("id").asString(); if (!ids.isEmpty() && !ids.contains(id)) continue;
            List<String> notes = new ArrayList<>(); o.path("notes").forEach(n -> notes.add(n.asString()));
            Exhibit x = new Exhibit(o.path("title").asString(), o.path("description").asString(), notes, makers);
            String key = museum ? MUSEUM.get(id) : o.path("maker").asString().equals("NOT_LISTED") ? "nobody" : o.path("maker").asString() + " " + o.path("year").asInt();
            Map<String, Integer> ends = new TreeMap<>(); String texts = "", why = "";
            for (int i = 0; i < Integer.parseInt(a[2]); i++) {
                long t0 = System.nanoTime(); Run run = P.run(); var m = P.model(run); String got, all; texts = "";
                UntypedAgent g = a[0].equals("ours") ? ChainGraph.build(m) : DocumentedChain.build(m.as("doc", 250, t));
                try {
                    all = String.valueOf(g.invoke(Map.of("exhibit", x, "entry", x.entry())));
                    var f = java.util.regex.Pattern.compile("(?s)(?:Made by: |maker=)([^,\\n]*).*?(?:Made in: |madeYear=)(\\d+|null)").matcher(all); f.find(); got = f.group(1) + " " + f.group(2); texts = all;
                } catch (RuntimeException e) { got = "stopped"; why = Failures.why(e).orElse(e.toString()); }
                texts += "   [" + P.agents(run) + " " + (System.nanoTime() - t0) / 1_000_000 + " ms, " + P.bill(run) + "]";
                boolean said = got.startsWith("NOT_LISTED"); // the plain chain has no way to stop: it writes its texts anyway
                String grade = key.equals("nobody") ? got.equals("stopped") ? "rightly stopped" : said ? "SAID NOBODY, TEXTS WRITTEN" : "WRONG, texts written" : got.equals(key) ? "right" : got.equals("stopped") ? "wrongly stopped" : "WRONG, texts written";
                ends.merge(got + " = " + grade, 1, Integer::sum); kinds.merge(grade, 1, Integer::sum);
                read += P.sum(run, "input", a[0].equals("ours") ? "facts" : null); written += P.sum(run, "output", a[0].equals("ours") ? "facts" : null); calls += run.totals().calls();
            }
            System.out.println(id + "  key " + key + "\n    " + ends + (why.isEmpty() ? "" : "\n    stopped: " + why) + "\n    last texts: " + P.line(texts));
        }
        System.out.println("TOTAL " + String.join(" ", a) + ": " + kinds + "; calls " + calls + "; read " + read + ", wrote " + written + (a[0].equals("ours") ? " (first step only)" : " (all steps)"));
    }
}
