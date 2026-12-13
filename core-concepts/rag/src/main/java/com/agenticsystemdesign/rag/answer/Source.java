package com.agenticsystemdesign.rag.answer;

import com.agenticsystemdesign.rag.answer.Answer.Citation;
import com.agenticsystemdesign.rag.retrieve.Passage;

/**
 * Something the model was shown under a label: a passage (S1, S2...) or a live-data result (D1, D2...). The
 * server keeps the exact text, so it can check a quote against what the model really read.
 */
public record Source(Citation citation, String text) {

    public String label() {
        return citation.label();
    }

    public static Source of(Passage p) {
        return new Source(new Citation(p.label(), p.docId(), p.revision(), p.title(), p.heading()), p.text());
    }

    /**
     * The wrapper the model reads a passage in. Attribute values and text are escaped so that text inside a
     * document can't close the tag and pose as the prompt's own instructions.
     */
    public static String wrap(String tag, String label, String attributes, String text) {
        return "<%s label=\"%s\" %s>\n%s\n</%s>".formatted(tag, label, attributes, text.replace("</", "<\\/"), tag);
    }

    public static String attr(String name, String value) {
        return name + "=\"" + value.replace("\"", "'").replace("\n", " ") + "\"";
    }

    public static String wrap(Passage p) {
        return wrap("source", p.label(), attr("doc", p.docId()) + " " + attr("title", p.title()) + " "
                + attr("section", p.heading()), p.text());
    }
}
