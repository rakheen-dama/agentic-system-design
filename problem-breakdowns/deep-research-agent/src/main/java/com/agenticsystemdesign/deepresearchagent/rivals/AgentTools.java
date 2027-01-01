package com.agenticsystemdesign.deepresearchagent.rivals;

import com.agenticsystemdesign.deepresearchagent.gateway.Form;
import com.agenticsystemdesign.deepresearchagent.gateway.ToolCall;
import com.agenticsystemdesign.deepresearchagent.gateway.ToolDefinition;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.search.OneLine;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import com.agenticsystemdesign.deepresearchagent.search.Web;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.node.ObjectNode;

/**
 * What one agent can do: search, and open a page that a search has named. What it asks for is checked, and noted in its
 * run. A page is text for the model and nothing else: no address on it is ever opened.
 */
final class AgentTools {

    /** It says ten, also to the agent that gets five: told "five", the small model did worse. */
    static final List<ToolDefinition> TOOLS = List.of(
            new ToolDefinition("search", "Searches the web. Gives the ten best pages: number, title, site, date and the"
                    + " beginning of the text.", Form.object("query", Form.text())),
            new ToolDefinition("open_page", "Gives the whole text of a page.", Form.object("page",
                    described("the page's number, such as S3"))));

    private static final Pattern NUMBER = Pattern.compile("S\\d+"); // the 4B also writes "\nS3" and "[S3]"

    private final Web web;
    private final int results;
    private final Run run;
    private final Map<String, String> names = new LinkedHashMap<>();   // S1 and its address
    private final Map<String, Page> opened = new LinkedHashMap<>();    // by address
    private final List<String> log = new ArrayList<>();

    AgentTools(Web web, int results, Run run) {
        this.web = web;
        this.results = results;
        this.run = run;
    }

    /** Every call gets an answer, also one that can't be done. */
    String use(ToolCall call) {
        if (call.name().equals("search")) {
            return search(argument(call, "query"));
        }
        Matcher number = NUMBER.matcher(argument(call, "page"));
        if (call.name().equals("open_page") && number.find() && names.containsKey(number.group())) {
            return open(names.get(number.group()));
        }
        log.add("  a call that can't be done");
        return "There is no such page. Use a number from the search results.";
    }

    private static String argument(ToolCall call, String name) {
        return call.arguments() == null ? "" : call.arguments().path(name).asString("");
    }

    private String search(String words) {
        List<Web.Hit> hits = web.search(words, results);
        run.record("SEARCH", Map.of("words", words, "brought", hits.stream().map(Web.Hit::url).toList()));
        log.addAll(Screen.fold("searched: " + OneLine.of(words), "  "));
        List<String> lines = new ArrayList<>();
        for (Web.Hit hit : hits) {
            String title = OneLine.of(hit.title());
            lines.add("[" + nameOf(hit.url()) + "] " + title + ". " + hit.site() + ", " + Told.date(hit.published())
                    + ". " + Told.paragraphs(hit.beginning() + "..."));
            log.add(Screen.cut("     " + nameOf(hit.url()) + " " + hit.site() + ", " + Told.date(hit.published())
                    + " \"" + title + "\""));
        }
        return lines.isEmpty() ? "Nothing found." : String.join("\n", lines);
    }

    private String open(String url) {
        Page page = web.open(url);
        opened.put(url, page);
        run.record("OPEN", Map.of("page", url));
        log.add(Screen.cut("  opened:   " + nameOf(url) + " " + page.site() + " \"" + OneLine.of(page.title()) + "\""));
        return Told.page(page);
    }

    private String nameOf(String url) {
        return names.entrySet().stream().filter(one -> one.getValue().equals(url)).map(Map.Entry::getKey).findFirst()
                .orElseGet(() -> {
                    String name = "S" + (names.size() + 1);
                    names.put(name, url);
                    return name;
                });
    }

    /** What it has read, in the order in which the searches named it. */
    Map<String, Page> opened() {
        Map<String, Page> byName = new LinkedHashMap<>();
        names.forEach((name, url) -> {
            if (opened.containsKey(url)) {
                byName.put(name, opened.get(url));
            }
        });
        return byName;
    }

    List<String> log() {
        return List.copyOf(log);
    }

    private static ObjectNode described(String description) {
        return Form.text().put("description", description);
    }
}
