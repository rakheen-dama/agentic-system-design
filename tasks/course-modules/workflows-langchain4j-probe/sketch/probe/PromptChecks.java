package com.agenticsystemdesign.workflows.chain;
import com.agenticsystemdesign.workflows.*;
import java.util.*;
class PromptChecks { public static void main(String[] a) throws Exception { try (Stub s = new Stub(null)) {
    ChainChecks.go(s, Stub.says(ChainChecks.THOMAS), Stub.says(ChainChecks.EDITH), Stub.says("a label"), Stub.says("a guide")); var json = tools.jackson.databind.json.JsonMapper.shared(); List<String> roles = new ArrayList<>(), texts = new ArrayList<>();
    for (String g : s.got) for (var m : json.readTree(g).path("messages")) { roles.add(m.path("role").asString()); texts.add(m.path("content").asString()); }
    var x = ChainChecks.COMPASS; String ours = Prompts.FACTS.replace("{{exhibit}}", """
Object: Pocket compass
Description: Brass

Curator's notes:
- "Thomas Varrick" on the dial
- receipt, 1866
- Edith's from 1859

Makers file:
- Thomas Varrick, worked 1815 to 1859
- Edith Varrick, worked 1859 to 1884""");
    P.check("H1 the model reads our words only", texts.get(0).equals(Prompts.READ) && texts.get(1).equals(ours) && texts.get(3).equals(ours) && texts.get(4).equals(ChainChecks.THOMAS) && texts.get(7).equals(x.entry() + "\nMade by: Edith Varrick\nMade in: 1866\n\n" + Prompts.LABEL), texts);
} } }
