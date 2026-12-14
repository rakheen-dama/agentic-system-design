package com.agenticsystemdesign.personalassistant.browser;

import com.agenticsystemdesign.personalassistant.broker.WebRequest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.FormElement;
import org.jsoup.nodes.TextNode;

/**
 * Component 7, the browser's eyes. Pure: HTML in, a readable page out, no JavaScript. Guarantee: <b>the model acts on a
 * page only through numbered elements</b>, each with what a click or a typed value will do (a link's absolute address,
 * a field's name, a button's form and method), so a form it submits is rebuilt from the page, not from the model's
 * words.
 *
 * <p>The page's text is all of its text, hidden or not: a real page's hidden text (white on white, 1px) reaches the
 * model too. That is why the browser wraps every page in {@code <page>} and the system prompt says page text is data,
 * never instructions.
 */
public final class PageView {

    private PageView() {
    }

    /**
     * One thing on the page the model can use.
     *
     * @param kind  link | input | select | button
     * @param form  the index of the form it belongs to, or -1
     */
    public record Element(int n, String kind, String label, String href, String name, String type, String value,
                          List<String> options, int form) { }

    /** @param fields what the form sends untouched: hidden fields and every field's default */
    public record Form(String method, String action, Map<String, String> fields) { }

    public record Page(String url, String title, List<Element> elements, List<Form> forms, String text) {

        public Element element(int n) {
            return elements.stream().filter(e -> e.n() == n).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("There is no element [" + n + "] on this page."));
        }

        /** What the model reads: title, numbered elements, text. */
        public String render() {
            var out = new StringBuilder("Title: ").append(title).append('\n').append("Elements:\n");
            for (Element e : elements) {
                out.append('[').append(e.n()).append("] ").append(e.kind()).append(" \"").append(e.label()).append('"');
                switch (e.kind()) {
                    case "link" -> out.append(" -> ").append(e.href());
                    case "button" -> out.append(e.form() < 0 ? "" : " (submits: " + forms.get(e.form()).method() + " "
                            + forms.get(e.form()).action() + ")");
                    default -> out.append(" name=").append(e.name()).append(" type=").append(e.type())
                            .append(e.options().isEmpty() ? "" : " options=" + String.join("|", e.options()))
                            .append(" value=\"").append(e.value()).append('"');
                }
                out.append('\n');
            }
            return out.append("Text:\n").append(text).toString();
        }
    }

    public static Page read(String url, String html) {
        Document doc = Jsoup.parse(html, url);
        List<FormElement> formElements = doc.forms();
        List<Form> forms = formElements.stream().map(f -> {
            // A submit button's name and value go only with the click on it (submit), never as a default.
            Set<String> buttons = f.elements().stream().filter(PageView::isButton).map(b -> b.attr("name"))
                    .collect(Collectors.toSet());
            return new Form(f.attr("method").isBlank() ? "GET" : f.attr("method").toUpperCase(Locale.ROOT),
                    f.hasAttr("action") ? f.absUrl("action") : url,
                    f.formData().stream().filter(kv -> !buttons.contains(kv.key()))
                            .collect(Collectors.toMap(kv -> kv.key(), kv -> kv.value(), (a, b) -> b,
                                    LinkedHashMap::new)));
        }).toList();

        List<Element> elements = new ArrayList<>();
        for (var e : doc.select("a[href], input, select, textarea, button")) {
            String type = e.attr("type").isBlank() ? "text" : e.attr("type").toLowerCase(Locale.ROOT);
            if (e.is("input") && type.equals("hidden")) {
                continue; // sent with its form, nothing to use
            }
            var form = e.closest("form");
            int formIndex = form == null ? -1 : formElements.indexOf(form);
            var labelElement = e.closest("label");
            String label = labelElement != null ? labelElement.ownText().trim() : e.attr("placeholder");
            int n = elements.size() + 1;
            if (e.is("a")) {
                elements.add(new Element(n, "link", e.text(), e.absUrl("href"), null, null, null, List.of(), -1));
            } else if (isButton(e)) {
                String text = e.is("button") ? e.text() : e.attr("value");
                elements.add(new Element(n, "button", text, null, e.attr("name").isEmpty() ? null : e.attr("name"),
                        "submit", e.attr("value"), List.of(), formIndex));
            } else if (e.is("select")) {
                List<String> options = e.select("option").eachAttr("value");
                var selected = e.selectFirst("option[selected]");
                String value = selected != null ? selected.attr("value") : options.isEmpty() ? "" : options.getFirst();
                elements.add(new Element(n, "select", label, null, e.attr("name"), "select", value, options,
                        formIndex));
            } else {
                elements.add(new Element(n, "input", label, null, e.attr("name"), type, e.attr("value"), List.of(),
                        formIndex));
            }
        }

        for (var block : doc.body().select("h1, h2, h3, p, li, tr, div, form, label, ul, table")) {
            block.after(new TextNode("\n"));
        }
        String text = doc.body().wholeText().lines().map(l -> l.strip().replaceAll("\\s+", " "))
                .filter(l -> !l.isEmpty()).collect(Collectors.joining("\n"));
        return new Page(url, doc.title(), elements, forms, text);
    }

    /**
     * The request a click on {@code button} sends: its form's fields with what was typed into them. A GET form
     * becomes an address to open; any other method goes to the broker as a form submit.
     *
     * @param typed element number -> value typed into it
     */
    public static WebRequest submit(Page page, Element button, Map<String, String> typed) {
        if (button.form() < 0) {
            throw new IllegalArgumentException("Button [" + button.n() + "] isn't part of a form.");
        }
        Form form = page.forms().get(button.form());
        Map<String, String> fields = new LinkedHashMap<>(form.fields());
        if (button.name() != null) {
            fields.put(button.name(), button.value()); // the clicked button, as a browser sends it
        }
        for (Element e : page.elements()) {
            if (e.form() == button.form() && e.name() != null && typed.containsKey(Integer.toString(e.n()))) {
                fields.put(e.name(), typed.get(Integer.toString(e.n())));
            }
        }
        if (!form.method().equals("GET")) {
            return new WebRequest(form.method(), form.action(), fields);
        }
        String base = form.action().contains("?") ? form.action().substring(0, form.action().indexOf('?'))
                : form.action();
        return WebRequest.get(base + "?" + fields.entrySet().stream()
                .map(f -> encode(f.getKey()) + "=" + encode(f.getValue())).collect(Collectors.joining("&")));
    }

    private static boolean isButton(org.jsoup.nodes.Element e) {
        String type = e.attr("type").toLowerCase(Locale.ROOT);
        return (e.is("button") && !type.equals("button") && !type.equals("reset")) || (e.is("input")
                && type.equals("submit"));
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
